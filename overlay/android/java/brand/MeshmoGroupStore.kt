package com.bitchat.android.brand

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistence for private groups, after bitchat iOS v1.8.0 GroupStore.swift: one symmetric key
 * per group and the metadata (roster, name, epoch). Both sit in encrypted preferences whose
 * master key is in the Android Keystore, like the app's identity keys (see EncryptionService),
 * and both are dropped by the panic wipe.
 */
class MeshmoGroupStore internal constructor(private val prefs: SharedPreferences) {
    companion object {
        private const val PREFS_NAME = "meshmo_groups"
        private const val KEY_GROUPS = "groups"
        private const val KEY_PREFIX = "key."
        private const val KEY_LEFT = "left"
        /** Groups left that are remembered; the oldest are forgotten first. */
        private const val MAX_LEFT = 200

        fun encrypted(context: Context): MeshmoGroupStore {
            val masterKey = MasterKey.Builder(context, MasterKey.DEFAULT_MASTER_KEY_ALIAS)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return MeshmoGroupStore(
                EncryptedSharedPreferences.create(
                    context,
                    PREFS_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            )
        }

        /** A well-sized id, a non-empty roster within the cap, and the creator in that roster. */
        private fun isWellFormed(group: MeshmoGroup): Boolean =
            group.groupID.size == MeshmoGroup.GROUP_ID_LENGTH &&
                group.members.isNotEmpty() &&
                group.members.size <= MeshmoGroup.MAX_MEMBERS &&
                group.creator != null

        private fun toJson(group: MeshmoGroup): JSONObject = JSONObject()
            .put("id", group.groupIDHex)
            .put("name", group.name)
            .put("epoch", group.epoch)
            .put("creator", group.creatorFingerprint)
            .put("members", JSONArray().apply {
                group.members.forEach {
                    put(
                        JSONObject()
                            .put("fingerprint", it.fingerprint)
                            .put("signingKey", Base64.encodeToString(it.signingKey, Base64.NO_WRAP))
                            .put("nickname", it.nickname)
                    )
                }
            })

        private fun fromJson(json: JSONObject): MeshmoGroup? = runCatching {
            val members = json.getJSONArray("members")
            MeshmoGroup(
                groupID = MeshmoGroupBytes.unhex(json.getString("id")) ?: return null,
                name = json.getString("name"),
                epoch = json.getLong("epoch"),
                members = (0 until members.length()).map {
                    val member = members.getJSONObject(it)
                    MeshmoGroupMember(
                        member.getString("fingerprint"),
                        Base64.decode(member.getString("signingKey"), Base64.NO_WRAP),
                        member.getString("nickname")
                    )
                },
                creatorFingerprint = json.getString("creator")
            )
        }.getOrNull()
    }

    private val state = MutableStateFlow(load())

    /** All groups this device is a member of, in creation or join order. */
    val groups: StateFlow<List<MeshmoGroup>> = state.asStateFlow()

    fun group(groupID: ByteArray): MeshmoGroup? = state.value.firstOrNull { it.hasGroupID(groupID) }

    /** The group behind a "group_" conversation id. */
    fun group(conversationID: String): MeshmoGroup? = MeshmoGroup.groupIDOf(conversationID)?.let(::group)

    /** Current-epoch symmetric key of the group. */
    fun key(groupID: ByteArray): ByteArray? =
        prefs.getString(KEY_PREFIX + MeshmoGroupBytes.hex(groupID), null)
            ?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }
            ?.takeIf { it.size == MeshmoGroup.KEY_LENGTH }

    /**
     * A new group with a random 16-byte id and 32-byte key at epoch 1, with the creator as sole
     * member. Null when it cannot be stored.
     */
    @Synchronized
    fun createGroup(name: String, creator: MeshmoGroupMember): MeshmoGroup? {
        val group = MeshmoGroup(
            groupID = MeshmoGroupBytes.random(MeshmoGroup.GROUP_ID_LENGTH),
            name = name,
            epoch = 1,
            members = listOf(creator),
            creatorFingerprint = creator.fingerprint
        )
        return group.takeIf { upsert(it, MeshmoGroupBytes.random(MeshmoGroup.KEY_LENGTH)) }
    }

    /**
     * Inserts or replaces a group and its current key. Refuses rosters over the cap, groups whose
     * creator is missing from the roster, and any change to the creator (fingerprint or signing
     * key) of a group already held, so that no caller can hand a known group to another creator.
     */
    @Synchronized
    fun upsert(group: MeshmoGroup, key: ByteArray): Boolean {
        if (key.size != MeshmoGroup.KEY_LENGTH || !isWellFormed(group)) return false
        val current = state.value
        val index = current.indexOfFirst { it.hasGroupID(group.groupID) }
        if (index >= 0 && !current[index].hasSameCreator(group)) return false
        val updated = if (index >= 0) current.toMutableList().also { it[index] = group } else current + group
        val saved = prefs.edit()
            .putString(KEY_PREFIX + group.groupIDHex, Base64.encodeToString(key, Base64.NO_WRAP))
            .putString(KEY_GROUPS, encode(updated))
            .putLeft(leftGroups() - group.groupIDHex)
            .commit()
        if (saved) state.value = updated
        return saved
    }

    /** Persist the new roster and key only once the outgoing state is ready. */
    @Synchronized
    fun rotateKey(
        groupID: ByteArray,
        members: List<MeshmoGroupMember>,
        prepareState: (MeshmoGroup, ByteArray) -> ByteArray?
    ): Pair<MeshmoGroup, ByteArray>? {
        val existing = group(groupID) ?: return null
        val rotated = existing.with(epoch = (existing.epoch + 1) and MeshmoGroup.MAX_EPOCH, members = members)
        val key = MeshmoGroupBytes.random(MeshmoGroup.KEY_LENGTH)
        val payload = prepareState(rotated, key) ?: return null
        return if (upsert(rotated, key)) rotated to payload else null
    }

    @Synchronized
    fun removeGroup(groupID: ByteArray): Boolean {
        val remaining = state.value.filterNot { it.hasGroupID(groupID) }
        val saved = prefs.edit()
            .remove(KEY_PREFIX + MeshmoGroupBytes.hex(groupID))
            .apply { if (remaining.isEmpty()) remove(KEY_GROUPS) else putString(KEY_GROUPS, encode(remaining)) }
            .commit()
        if (saved) state.value = remaining
        return saved
    }

    /**
     * Removes the group and remembers that we left it: its creator, who is not told, still
     * sends us each new state. A group stored again (a new invite) is no longer left.
     */
    @Synchronized
    fun leaveGroup(groupID: ByteArray): Boolean {
        val id = MeshmoGroupBytes.hex(groupID)
        // Remembered first: a group removed without it would come back at the next update.
        if (!prefs.edit().putLeft((leftGroups() - id + id).takeLast(MAX_LEFT)).commit()) return false
        return removeGroup(groupID)
    }

    fun hasLeft(groupID: ByteArray): Boolean = MeshmoGroupBytes.hex(groupID) in leftGroups()

    private fun leftGroups(): List<String> =
        prefs.getString(KEY_LEFT, null)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()

    private fun SharedPreferences.Editor.putLeft(ids: List<String>): SharedPreferences.Editor =
        if (ids.isEmpty()) remove(KEY_LEFT) else putString(KEY_LEFT, ids.joinToString(","))

    /** Panic wipe: every group key and all metadata, from memory and from storage. */
    @Synchronized
    fun wipe(): Boolean {
        state.value = emptyList()
        return prefs.edit().clear().commit()
    }

    private fun encode(groups: List<MeshmoGroup>): String =
        JSONArray().apply { groups.forEach { put(toJson(it)) } }.toString()

    /** Only well-formed groups whose key is still stored are usable; one entry per group id. */
    private fun load(): List<MeshmoGroup> {
        val stored = prefs.getString(KEY_GROUPS, null) ?: return emptyList()
        val array = runCatching { JSONArray(stored) }.getOrNull() ?: return emptyList()
        val seen = HashSet<String>()
        return (0 until array.length())
            .mapNotNull { array.optJSONObject(it)?.let(::fromJson) }
            .filter { isWellFormed(it) && seen.add(it.groupIDHex) && key(it.groupID) != null }
    }
}
