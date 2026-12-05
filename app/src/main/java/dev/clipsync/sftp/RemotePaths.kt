package dev.clipsync.sftp

object RemotePaths {
    const val PART_SUFFIX = ".part"
    const val PROBE_NAME = ".clip-sync-probe"

    fun projectsRoot(home: String, folder: String): String {
        var f = folder.trim()
        if (f.length > 1) f = f.trimEnd('/').ifEmpty { "/" }
        return when {
            f.isEmpty() || f == "~" -> home
            f.startsWith("~/") -> join(home, f.drop(2))
            f.startsWith("/") -> f
            else -> join(home, f)
        }
    }

    fun projectDir(home: String, folder: String, project: String): String =
        join(projectsRoot(home, folder), project)

    fun file(home: String, folder: String, project: String, name: String): String =
        join(projectDir(home, folder, project), name)

    fun part(home: String, folder: String, project: String, name: String): String =
        file(home, folder, project, name) + PART_SUFFIX

    fun probeFile(home: String, folder: String): String = join(projectsRoot(home, folder), PROBE_NAME)

    fun display(folder: String, name: String): String = folder.trimEnd('/') + "/" + name

    fun isPart(name: String): Boolean = name.endsWith(PART_SUFFIX)

    private fun join(a: String, b: String): String = a.trimEnd('/') + "/" + b.trimStart('/')
}
