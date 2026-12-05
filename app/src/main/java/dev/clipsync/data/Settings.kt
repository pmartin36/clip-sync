package dev.clipsync.data

data class Address(val label: String, val host: String)

enum class AutoOffDelay(val millis: Long?) {
    MIN_30(1_800_000), HOUR_1(3_600_000), HOUR_2(7_200_000), HOUR_4(14_400_000), NEVER(null)
}

data class Settings(
    val username: String = "",
    val projectsFolder: String = "~/Videos/YouTube",
    val port: Int = 22,
    val addresses: List<Address> = emptyList(),
    val allowMobileData: Boolean = false,
    val tagPhotos: Boolean = false,
    val autoOffDelay: AutoOffDelay = AutoOffDelay.HOUR_2,
    val currentProject: ProjectName? = null,
    val trustedHostKeyFingerprint: String? = null,
    val uploadNowActive: Boolean = false,
)
