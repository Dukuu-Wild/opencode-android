package com.opencode.android.engine

import java.io.File

object CpuFeatures {

    /**
     * ARMv8.0 SoCs (2016-2017: Cortex-A53/A72 era) lack LSE atomics and crash Bun's
     * optimizing JIT tiers with SIGILL. Detected via the `atomics` flag in /proc/cpuinfo.
     * Verified on Snapdragon 650 (SO-02J), 2026-07-09 — see INVESTIGATION.md.
     */
    val hasLseAtomics: Boolean by lazy {
        runCatching {
            File("/proc/cpuinfo").useLines { lines ->
                lines.firstOrNull { it.startsWith("Features") }
                    ?.substringAfter(':')
                    ?.trim()
                    ?.split(' ')
                    ?.contains("atomics")
            } ?: false
        }.getOrDefault(false)
    }

    /** Env vars for the opencode process on CPUs where the optimizing JIT would SIGILL. */
    fun bunCompatEnv(): Map<String, String> =
        if (hasLseAtomics) emptyMap()
        else mapOf(
            "BUN_JSC_useDFGJIT" to "0",
            "BUN_JSC_useFTLJIT" to "0",
        )
}
