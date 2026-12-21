package com.dedseec.ddm.engine

/** How a new download starts: right away, waiting in the list, or at the scheduled time. */
enum class StartMode(val label: String) { NOW("Start now"), QUEUE("Add stopped"), SCHEDULE("At scheduled time") }

/** Choices made in the download popup. Defaults keep the old behaviour. */
data class AddOptions(
    /** File name (HTTP) or base name without extension (videos). Null = automatic. */
    val name: String? = null,
    /** Sub-folder of Download/DDM. Null = by category / folder rule. */
    val subdir: String? = null,
    /** Connections for this download. 0 = Settings value. */
    val threads: Int = 0,
    val start: StartMode = StartMode.NOW,
    /** Per-download conditions. Null = use the defaults from Settings. */
    val conditions: Conditions.Spec? = null,
    /** Stealth: save straight into the private vault. Null = Settings default. */
    val toVault: Boolean? = null,
    /** Checksum to verify when finished (hex). */
    val expectedHash: String? = null,
)
