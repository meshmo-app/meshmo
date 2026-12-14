package com.bitchat.android.brand

import kotlin.random.Random

/**
 * Random nicknames for the welcome screen: an animal and an adjective, in the app's language.
 * French adjectives agree with the animal's gender. Every result fits [MAX_LENGTH].
 */
object BrandNicknames {
    /** Longest name the welcome screen and the settings accept, in characters. */
    const val MAX_LENGTH = 24

    private data class Animal(val name: String, val feminine: Boolean)

    private val frenchAnimals = listOf(
        Animal("Renard", false), Animal("Hibou", false), Animal("Héron", false), Animal("Blaireau", false),
        Animal("Lynx", false), Animal("Castor", false), Animal("Merle", false), Animal("Lièvre", false),
        Animal("Loutre", true), Animal("Mésange", true), Animal("Chouette", true), Animal("Hirondelle", true),
        Animal("Belette", true), Animal("Pie", true), Animal("Grenouille", true), Animal("Luciole", true),
    )

    // Masculine form, then feminine form.
    private val frenchAdjectives = listOf(
        "Curieux" to "Curieuse", "Discret" to "Discrète", "Rieur" to "Rieuse", "Pressé" to "Pressée",
        "Rêveur" to "Rêveuse", "Malin" to "Maligne", "Tranquille" to "Tranquille", "Bavard" to "Bavarde",
        "Agile" to "Agile", "Joyeux" to "Joyeuse", "Têtu" to "Têtue", "Nocturne" to "Nocturne",
    )

    private val englishAnimals = listOf(
        "Fox", "Owl", "Heron", "Badger", "Lynx", "Beaver", "Blackbird", "Hare",
        "Otter", "Robin", "Swallow", "Weasel", "Magpie", "Frog", "Firefly", "Wren",
    )

    private val englishAdjectives = listOf(
        "Curious", "Quiet", "Cheerful", "Hasty", "Dreamy", "Clever",
        "Calm", "Chatty", "Nimble", "Merry", "Stubborn", "Nocturnal",
    )

    /** A new nickname, never equal to [current]. */
    fun random(language: String, current: String = "", random: Random = Random.Default): String {
        while (true) {
            val candidate = if (language == "fr") {
                val animal = frenchAnimals.random(random)
                val (masculine, feminine) = frenchAdjectives.random(random)
                "${animal.name} ${if (animal.feminine) feminine else masculine}"
            } else {
                "${englishAdjectives.random(random)} ${englishAnimals.random(random)}"
            }
            if (candidate != current.trim()) return candidate
        }
    }
}
