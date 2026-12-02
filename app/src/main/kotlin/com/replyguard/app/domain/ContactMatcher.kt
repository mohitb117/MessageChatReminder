package com.replyguard.app.domain

data class ContactMatch(
  val personKey: String,
  val personName: String,
)

object ContactMatcher {

  private val SYSTEM_TITLES =
    setOf(
      "whatsapp",
      "whatsapp business",
      "checking for new messages",
      "backing up messages",
      "restoring media",
      "finished backup",
    )

  fun matchWatchedPerson(
    candidateTitle: String?,
    watchedNames: List<String>,
    partialMatch: Boolean,
  ): ContactMatch? {
    val cleaned = candidateTitle?.trim().orEmpty()
    if (cleaned.isEmpty()) return null
    val lowerCandidate = cleaned.lowercase()
    if (lowerCandidate in SYSTEM_TITLES) return null

    for (rawName in watchedNames) {
      val name = rawName.trim()
      if (name.isEmpty()) continue
      val lowerName = name.lowercase()
      val matched =
        if (partialMatch) {
          lowerCandidate.contains(lowerName)
        } else {
          lowerCandidate == lowerName
        }
      if (matched) return ContactMatch(personKey = lowerName, personName = name)
    }
    return null
  }

  fun matchesWatchedContact(
    candidateTitle: String?,
    watchedNames: List<String>,
    partialMatch: Boolean,
  ): String? {
    return matchWatchedPerson(candidateTitle, watchedNames, partialMatch)?.personName
  }

  /**
   * Returns true when a WhatsApp conversation subtitle looks like a group chat participant list
   * (e.g. "You, Ashima, Mom" or "3 participants") rather than a 1:1 status ("online", "last seen...",
   * "typing...", or empty).
   */
  fun looksLikeGroupSubtitle(subtitle: String?): Boolean {
    val cleaned = subtitle?.trim().orEmpty()
    if (cleaned.isEmpty()) return false
    val lower = cleaned.lowercase()
    if (lower.startsWith("you,") || lower.contains(", ")) return true
    if (lower.contains("participant") || lower.contains("members")) return true
    return false
  }
}
