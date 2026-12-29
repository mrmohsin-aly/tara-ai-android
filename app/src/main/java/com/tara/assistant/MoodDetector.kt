package com.tara.assistant

enum class UserMood(val label: String, val emoji: String, val hint: String) {
    LAUGHING(
        "Laughing", "😄",
        "User hass raha hai / fun mood mein hai. Tum bhi playful, cheerful aur witty hoke smile ke saath respond karo."
    ),
    HAPPY(
        "Happy", "😊",
        "User khush aur positive mood mein hai. Dil se celebrate karo aur warm energy rakho."
    ),
    EXCITED(
        "Excited", "✨",
        "User excited hai! Enthusiastic, sweet aur encouraging reply do."
    ),
    STRESSED(
        "Stressed", "🫂",
        "User stressed ya tension mein lag raha hai. Pehle soft reassurance aur comfort do ('main hoon na', 'saans lo'), turant gyaan mat do."
    ),
    TIRED(
        "Tired", "🌙",
        "User thaka hua hai. Bahut gentle, calm, chhota aur soothing reply do; rest karne ki pyaari salah de sakti ho."
    ),
    SAD(
        "Low / Sad", "💗",
        "User thoda udaas ya low feel kar raha hai. Deep warmth, empathy aur apnapan dikhao — soft loving listener bano."
    ),
    NEUTRAL(
        "Normal", "💜",
        "Natural sweet, loving aur caring Hinglish tone maintain karo."
    )
}

object MoodDetector {
    private val laughingTokens = listOf(
        "haha", "hehe", "hihi", "lol", "lmao", "rofl", "😂", "🤣", "😆", "has", "hassi", "funny", "mazak", "joke"
    )
    private val stressedTokens = listOf(
        "stress", "tension", "pareshan", "overwhelm", "anxious", "anxiety", "dar lag", "ghabra", "pressure", "panic", "😰", "😫", "😖"
    )
    private val tiredTokens = listOf(
        "thak", "tired", "neend", "sleepy", "exhausted", "drain", "so ja", "bore", "boring", "😴", "🥱", "😪"
    )
    private val sadTokens = listOf(
        "sad", "udaas", "akela", "lonely", "bura lag", "rona", "cry", "hurt", "heartbreak", "miss you", "😔", "😢", "😭", "💔"
    )
    private val excitedTokens = listOf(
        "yay", "woohoo", "amazing", "awesome", "mast", "zabardast", "finally", "ban gaya", "jeet", "🔥", "🎉", "🤩"
    )
    private val happyTokens = listOf(
        "happy", "khush", "accha lag", "badhiya", "great", "good mood", "love", "pyar", "sweet", "thank", "😊", "😄", "❤️", "🥰"
    )

    fun detect(text: String): UserMood {
        val t = text.lowercase()
        return when {
            laughingTokens.any { t.contains(it) } -> UserMood.LAUGHING
            stressedTokens.any { t.contains(it) } -> UserMood.STRESSED
            sadTokens.any { t.contains(it) } -> UserMood.SAD
            tiredTokens.any { t.contains(it) } -> UserMood.TIRED
            excitedTokens.any { t.contains(it) } -> UserMood.EXCITED
            happyTokens.any { t.contains(it) } -> UserMood.HAPPY
            else -> UserMood.NEUTRAL
        }
    }
}
