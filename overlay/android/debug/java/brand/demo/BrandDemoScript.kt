package com.bitchat.android.brand.demo

/**
 * Fictional content of the store screenshot demo, in French or English. Pure data, so it can
 * be unit tested; [BrandDemoSeeder] turns it into in-memory app state.
 */
object BrandDemoScript {
    /** A person of the demo. [inRange]: within Bluetooth range, otherwise reached by antenna. */
    data class Person(val name: String, val peerID: String, val inRange: Boolean)

    /** One message. [from] is null for my own; [minute] counts from midnight, local time. */
    data class Line(val from: String?, val text: String, val minute: Int)

    enum class Route { BLUETOOTH, ANTENNA }

    data class Conversation(val with: Person, val route: Route, val lines: List<Line>)

    /** Someone outside the contacts who wrote by antenna: a [name] heard in the room, or an [address] alone. */
    data class Request(val name: String?, val address: String?, val text: String, val minute: Int)

    data class Script(
        val people: List<Person>,
        val conversations: List<Conversation>,
        /** Public Bluetooth room "Around me". */
        val aroundMe: List<Line>,
        /** Public antenna room "Farther away"; authors are reached by antenna only. */
        val fartherAway: List<Line>,
        val requests: List<Request>,
        val antennaName: String,
        val antennaBattery: Int,
        val antennaAirtimePercent: Double,
    )

    const val MY_PEER_ID = "6d2f0c41a9e85b37"
    const val ANTENNA_BLUETOOTH_ADDRESS = "C4:DE:E2:19:3F:2A"
    /** 32 hex digits, the form of an LXMF address. */
    const val MY_LXMF_ADDRESS = "8f3c2a9d41e07b6c5d18a2f09e4b7c31"

    private const val NBSP = ' '

    /** Script for an app language code ("fr", "en"...); any language but French gets English. */
    fun build(language: String): Script {
        val french = language.lowercase().startsWith("fr")
        val lea = Person("Léa", "a1c4e7f02b5d8e13", inRange = true)
        val sami = Person("Sami", "b7e2d9c41f0a6385", inRange = true)
        val ines = Person("Inès", "c3f8a2e7d10b4c96", inRange = true)
        val noe = Person("Noé", "d5a9b3c8e2f17a40", inRange = true)
        val karim = Person("Karim", "e8d1c6b4a3f2097d", inRange = false)
        val hut = if (french) "Refuge du Lac" else "Lake Hut"
        val marc = "Marc"
        fun t(fr: String, en: String) = if (french) frenchSpacing(fr) else en

        val karimChat = Conversation(
            karim, Route.ANTENNA, listOf(
                Line(karim.name, t("Le réseau est mort ici, tu me reçois ?", "The network is dead here, can you hear me?"), 10 * 60 + 48),
                Line(null, t("Cinq sur cinq, ça passe par l’antenne.", "Loud and clear, it’s going through the antenna."), 10 * 60 + 51),
                Line(karim.name, t("Super. Je suis au col, le sentier est sec.", "Great. I’m at the pass, the trail is dry."), 11 * 60 + 3),
                Line(null, t("On se retrouve au refuge à 18 h.", "Let’s meet at the hut at 6 pm."), 11 * 60 + 6),
            )
        )
        val samiChat = Conversation(
            sami, Route.BLUETOOTH, listOf(
                Line(sami.name, t("Vous êtes où ? Je suis au bar avec Inès.", "Where are you? I’m at the bar with Inès."), 11 * 60 + 14),
                Line(null, t("Côté scène B, on vous attend.", "By stage B, we’re waiting for you."), 11 * 60 + 16),
                Line(sami.name, t("On prend de l’eau et on arrive !", "Grabbing some water, on our way!"), 11 * 60 + 19),
            )
        )
        val leaChat = Conversation(
            lea, Route.BLUETOOTH, listOf(
                Line(lea.name, t("Bien arrivée ! Et toi ?", "Made it in! You?"), 11 * 60 + 12),
                Line(null, t("Dans la file, ça avance doucement.", "Still in the queue, it’s moving slowly."), 11 * 60 + 15),
                Line(lea.name, t("Tu es où ? Impossible d’appeler, tout sature.", "Where are you? Calls won’t go through, the network is jammed."), 11 * 60 + 31),
                Line(null, t("Je suis à l’entrée, côté scène B.", "I’m at the entrance, by stage B."), 11 * 60 + 33),
                Line(lea.name, t("J’arrive dans 5 min, garde-moi une place !", "Be there in 5 min, save me a spot!"), 11 * 60 + 34),
                Line(null, t("Devant la régie son, à gauche.", "In front of the sound desk, on the left."), 11 * 60 + 36),
                Line(lea.name, t("Je te vois ! Chapeau jaune ?", "I can see you! Yellow hat?"), 11 * 60 + 41),
                Line(null, t("Oui, je te fais signe.", "Yes, I’m waving at you."), 11 * 60 + 42),
            )
        )
        val aroundMe = listOf(
            Line(ines.name, t("Quelqu’un a vu un sac bleu près du bar ?", "Has anyone seen a blue bag near the bar?"), 11 * 60 + 8),
            Line(noe.name, t("Oui, il est au stand info, à l’entrée.", "Yes, it’s at the info booth, by the entrance."), 11 * 60 + 10),
            Line(ines.name, t("Merci, je l’ai récupéré !", "Thanks, got it back!"), 11 * 60 + 17),
            Line(sami.name, t("La scène B commence dans 20 min.", "Stage B starts in 20 min."), 11 * 60 + 25),
            Line(lea.name, t("Point d’eau gratuit derrière la régie.", "Free water point behind the sound desk."), 11 * 60 + 38),
            Line(noe.name, t("Plus de réseau mobile ici, mais ça passe par Bluetooth.", "No mobile signal here, but Bluetooth gets through."), 11 * 60 + 44),
        )
        val fartherAway = listOf(
            Line(hut, t("Météo : orage possible après 17 h, prudence sur les crêtes.", "Weather: storms likely after 5 pm, take care on the ridges."), 10 * 60 + 40),
            Line(karim.name, t("Bien reçu, on sera au refuge avant 17 h.", "Copy that, we’ll be at the hut before 5."), 10 * 60 + 55),
            Line(marc, t("Coupure de courant dans tout le village, quelqu’un capte ?", "Power cut across the village, anyone receiving?"), 11 * 60 + 21),
            Line(hut, t("On te reçoit, Marc. Ici la radio passe, pas Internet.", "We hear you, Marc. Radio works up here, no Internet."), 11 * 60 + 23),
        )
        return Script(
            people = listOf(lea, sami, ines, noe, karim),
            // Oldest conversation first, so the latest one ends up on top of the list.
            conversations = listOf(karimChat, samiChat, leaChat),
            aroundMe = aroundMe,
            fartherAway = fartherAway,
            requests = listOf(
                Request("Camille", null, t("Salut ! On s’est parlé dans « Plus loin ». Tu montes au refuge demain ?",
                    "Hi! We talked in “Farther away”. Are you going up to the hut tomorrow?"), 9 * 60 + 40),
                Request(null, "3f9a81c4" + "5d20e7b6".repeat(3), t("Bonjour, tu captes depuis quel sommet ?",
                    "Hello, which summit are you receiving from?"), 8 * 60 + 15),
            ),
            antennaName = "RNode 3F2A",
            antennaBattery = 82,
            antennaAirtimePercent = 2.6,
        )
    }

    /**
     * French typography: a non-breaking space before : ; ? ! and inside « ». Replaces the
     * plain space the text was typed with, and adds one where none was typed.
     */
    fun frenchSpacing(text: String): String {
        val out = StringBuilder()
        for ((i, c) in text.withIndex()) {
            when {
                c in ":;?!" -> {
                    if (out.isNotEmpty() && out.last() == ' ') out.setLength(out.length - 1)
                    if (out.isNotEmpty() && out.last() != NBSP) out.append(NBSP)
                    out.append(c)
                }
                c == '«' -> {
                    out.append(c)
                    if (i + 1 < text.length && text[i + 1] != ' ' && text[i + 1] != NBSP) out.append(NBSP)
                }
                c == '»' -> {
                    if (out.isNotEmpty() && out.last() == ' ') out.setLength(out.length - 1)
                    if (out.isNotEmpty() && out.last() != NBSP) out.append(NBSP)
                    out.append(c)
                }
                c == ' ' && out.isNotEmpty() && out.last() == '«' -> out.append(NBSP)
                // "18 h", "5 min": a number stays with its unit.
                c == ' ' && i > 0 && text[i - 1].isDigit() -> out.append(NBSP)
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    /** Every text of [script], for checks. */
    fun texts(script: Script): List<String> =
        script.conversations.flatMap { c -> c.lines.map { it.text } } +
            script.aroundMe.map { it.text } + script.fartherAway.map { it.text } + script.requests.map { it.text } +
            script.people.map { it.name } + script.fartherAway.mapNotNull { it.from }
}
