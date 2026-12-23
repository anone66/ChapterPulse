package com.chapterpulse.core.update

/**
 * 语义化版本号比较器：支持 `v1.1.0`、`1.10.2`、`1.2.0-beta.1` 等常见 GitHub Release 标签格式。
 */
object VersionComparator {

    fun normalizeVersion(raw: String): String {
        return raw.trim().removePrefix("v").removePrefix("V").trim()
    }

    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        return compare(remoteTag, currentVersion) > 0
    }

    fun compare(v1Raw: String, v2Raw: String): Int {
        val v1 = normalizeVersion(v1Raw)
        val v2 = normalizeVersion(v2Raw)
        if (v1 == v2) return 0

        val main1 = v1.substringBefore('-')
        val pre1 = v1.substringAfter('-', "")
        val main2 = v2.substringBefore('-')
        val pre2 = v2.substringAfter('-', "")

        val parts1 = main1.split('.').map { it.toIntOrNull() ?: 0 }
        val parts2 = main2.split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(parts1.size, parts2.size)

        for (i in 0 until maxLen) {
            val n1 = parts1.getOrElse(i) { 0 }
            val n2 = parts2.getOrElse(i) { 0 }
            if (n1 != n2) return n1.compareTo(n2)
        }

        // Stable release > pre-release (e.g. 1.2.0 > 1.2.0-beta.1)
        if (pre1.isEmpty() && pre2.isNotEmpty()) return 1
        if (pre1.isNotEmpty() && pre2.isEmpty()) return -1
        return pre1.compareTo(pre2)
    }
}
