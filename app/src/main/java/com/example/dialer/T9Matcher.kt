package com.example.dialer

import com.example.core.data.ContactEntity

/**
 * Predictive T9 keypad matcher supporting both digit-to-letter T9 sequences
 * (e.g. "2539" -> "Alex") and direct phone number / SIP URI / text search.
 */
object T9Matcher {

    fun toT9Digits(text: String): String = buildString(text.length) {
        for (ch in text.lowercase()) {
            when (ch) {
                in '0'..'9' -> append(ch)
                'a', 'b', 'c' -> append('2')
                'd', 'e', 'f' -> append('3')
                'g', 'h', 'i' -> append('4')
                'j', 'k', 'l' -> append('5')
                'm', 'n', 'o' -> append('6')
                'p', 'q', 'r', 's' -> append('7')
                't', 'u', 'v' -> append('8')
                'w', 'x', 'y', 'z' -> append('9')
            }
        }
    }

    fun filterContacts(contacts: List<ContactEntity>, query: String): List<ContactEntity> {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return emptyList()

        val lower = cleaned.lowercase()
        val digitsOnly = cleaned.filter { it.isDigit() }
        val isNumericQuery = cleaned.all { it.isDigit() || it in "+*#- ()" }

        return contacts
            .mapNotNull { contact ->
                val score = scoreContact(contact, lower, digitsOnly, isNumericQuery)
                if (score > 0) contact to score else null
            }
            .sortedWith(
                compareByDescending<Pair<ContactEntity, Int>> { it.second }
                    .thenByDescending { it.first.isFavorite }
                    .thenBy { it.first.name.lowercase() }
            )
            .map { it.first }
    }

    private fun scoreContact(
        contact: ContactEntity,
        lowerQuery: String,
        digitsQuery: String,
        isNumericQuery: Boolean,
    ): Int {
        val nameLower = contact.name.lowercase()
        val numberDigits = contact.phoneNumber.filter { it.isDigit() }
        val sipLower = contact.sipUri.lowercase()

        if (nameLower.startsWith(lowerQuery)) return 100
        if (nameLower.contains(lowerQuery)) return 85
        if (sipLower.isNotEmpty() && sipLower.contains(lowerQuery)) return 80

        if (digitsQuery.isNotEmpty()) {
            if (numberDigits.startsWith(digitsQuery)) return 95
            if (numberDigits.contains(digitsQuery)) return 75
            if (isNumericQuery) {
                val fullNameT9 = toT9Digits(contact.name)
                if (fullNameT9.startsWith(digitsQuery)) return 90
                val wordsT9 = contact.name.split(Regex("\\s+")).map { toT9Digits(it) }
                if (wordsT9.any { it.startsWith(digitsQuery) }) return 88
                if (fullNameT9.contains(digitsQuery)) return 65
            }
        }
        return 0
    }
}
