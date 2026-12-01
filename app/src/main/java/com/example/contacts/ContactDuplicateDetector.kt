package com.example.contacts

import com.example.core.data.ContactEntity

data class DuplicateContactCluster(
    val reason: String,
    val primary: ContactEntity,
    val duplicates: List<ContactEntity>,
)

/**
 * Pure, deterministic duplicate contact detector matching by normalized phone suffix,
 * identical SIP URI, or identical normalized contact name.
 */
object ContactDuplicateDetector {

    fun findDuplicateClusters(contacts: List<ContactEntity>): List<DuplicateContactCluster> {
        if (contacts.size < 2) return emptyList()

        val clusters = mutableListOf<DuplicateContactCluster>()
        val assignedIds = mutableSetOf<Long>()

        // 1. Phone number duplicates (last 7..10 digits for international/local equivalence)
        val byPhone = contacts
            .filter { normalizePhoneKey(it.phoneNumber) != null }
            .groupBy { normalizePhoneKey(it.phoneNumber)!! }

        byPhone.values.filter { it.size > 1 }.forEach { group ->
            val ungrouped = group.filter { it.id !in assignedIds }
            if (ungrouped.size > 1) {
                val sorted = sortForPrimary(ungrouped)
                clusters.add(
                    DuplicateContactCluster(
                        reason = "Matching phone number (${sorted.first().phoneNumber})",
                        primary = sorted.first(),
                        duplicates = sorted.drop(1),
                    )
                )
                ungrouped.forEach { assignedIds.add(it.id) }
            }
        }

        // 2. SIP URI duplicates
        val bySip = contacts
            .filter { it.id !in assignedIds && it.sipUri.isNotBlank() }
            .groupBy { it.sipUri.trim().lowercase().removePrefix("sip:").removePrefix("sips:") }

        bySip.values.filter { it.size > 1 }.forEach { group ->
            val sorted = sortForPrimary(group)
            clusters.add(
                DuplicateContactCluster(
                    reason = "Matching SIP URI (${sorted.first().sipUri})",
                    primary = sorted.first(),
                    duplicates = sorted.drop(1),
                )
            )
            group.forEach { assignedIds.add(it.id) }
        }

        // 3. Exact normalized name duplicates
        val byName = contacts
            .filter { it.id !in assignedIds && it.name.isNotBlank() }
            .groupBy { it.name.trim().lowercase().replace(Regex("\\s+"), " ") }

        byName.values.filter { it.size > 1 }.forEach { group ->
            val sorted = sortForPrimary(group)
            clusters.add(
                DuplicateContactCluster(
                    reason = "Same contact name (${sorted.first().name})",
                    primary = sorted.first(),
                    duplicates = sorted.drop(1),
                )
            )
            group.forEach { assignedIds.add(it.id) }
        }

        return clusters
    }

    fun normalizePhoneKey(rawPhone: String): String? {
        val digits = rawPhone.filter(Char::isDigit)
        if (digits.length < 7) return null
        return if (digits.length > 10) digits.takeLast(10) else digits
    }

    private fun sortForPrimary(group: List<ContactEntity>): List<ContactEntity> =
        group.sortedWith(
            compareByDescending<ContactEntity> { it.isFavorite }
                .thenByDescending { it.speedDialSlot != null }
                .thenByDescending { (if (it.phoneNumber.isNotBlank()) 1 else 0) + (if (it.sipUri.isNotBlank()) 1 else 0) }
                .thenByDescending { it.notes.length }
                .thenBy { it.id }
        )
}
