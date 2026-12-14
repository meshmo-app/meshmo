import Foundation

/// Random nicknames for the welcome screen: an animal and an adjective, in the app's language.
/// French adjectives agree with the animal's gender. Every result fits `maxLength`.
/// Same lists as the Android app (BrandNicknames.kt).
enum BrandNicknames {
    /// The longest name the welcome screen and the settings accept, in characters.
    static let maxLength = 24

    private static let frenchAnimals: [(name: String, feminine: Bool)] = [
        ("Renard", false), ("Hibou", false), ("Héron", false), ("Blaireau", false),
        ("Lynx", false), ("Castor", false), ("Merle", false), ("Lièvre", false),
        ("Loutre", true), ("Mésange", true), ("Chouette", true), ("Hirondelle", true),
        ("Belette", true), ("Pie", true), ("Grenouille", true), ("Luciole", true),
    ]

    /// Masculine form, then feminine form.
    private static let frenchAdjectives: [(String, String)] = [
        ("Curieux", "Curieuse"), ("Discret", "Discrète"), ("Rieur", "Rieuse"), ("Pressé", "Pressée"),
        ("Rêveur", "Rêveuse"), ("Malin", "Maligne"), ("Tranquille", "Tranquille"), ("Bavard", "Bavarde"),
        ("Agile", "Agile"), ("Joyeux", "Joyeuse"), ("Têtu", "Têtue"), ("Nocturne", "Nocturne"),
    ]

    private static let englishAnimals = [
        "Fox", "Owl", "Heron", "Badger", "Lynx", "Beaver", "Blackbird", "Hare",
        "Otter", "Robin", "Swallow", "Weasel", "Magpie", "Frog", "Firefly", "Wren",
    ]

    private static let englishAdjectives = [
        "Curious", "Quiet", "Cheerful", "Hasty", "Dreamy", "Clever",
        "Calm", "Chatty", "Nimble", "Merry", "Stubborn", "Nocturnal",
    ]

    /// A new nickname in the language the app is shown in, never equal to `current`.
    static func random(current: String = "") -> String {
        let french = Bundle.main.preferredLocalizations.first?.hasPrefix("fr") == true
        while true {
            let candidate: String
            if french, let animal = frenchAnimals.randomElement(), let adjective = frenchAdjectives.randomElement() {
                candidate = "\(animal.name) \(animal.feminine ? adjective.1 : adjective.0)"
            } else {
                candidate = "\(englishAdjectives.randomElement()!) \(englishAnimals.randomElement()!)"
            }
            if candidate != current.trimmingCharacters(in: .whitespaces) { return candidate }
        }
    }
}
