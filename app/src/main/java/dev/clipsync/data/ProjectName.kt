package dev.clipsync.data

@JvmInline
value class ProjectName private constructor(val value: String) {
    companion object {
        /** Trims; null for empty/blank, any '/', exactly "." or "..". */
        fun parse(raw: String): ProjectName? {
            val name = raw.trim()
            if (name.isEmpty() || '/' in name || name == "." || name == "..") return null
            return ProjectName(name)
        }
    }
}
