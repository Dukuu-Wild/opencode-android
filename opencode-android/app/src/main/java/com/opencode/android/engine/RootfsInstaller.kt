package com.opencode.android.engine

import android.content.Context
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * Extracts the bundled Alpine rootfs (assets/rootfs.tar.gz) into filesDir/rootfs on first
 * launch. Executables inside are NOT a W^X problem: they are run by proot's own ELF loader,
 * never by execve() (TASK §4.7).
 */
class RootfsInstaller(private val context: Context) {

    val rootfsDir: File get() = File(context.filesDir, "rootfs")
    private val versionMarker: File get() = File(rootfsDir, ".installed-version")

    /** Bump when assets/rootfs.tar.gz changes; forces re-extraction on app update. */
    private val bundledVersion = "2" // opencode 1.19.0 + alpine + git + libstdc++/libgcc

    /** Guest home: auth.json, opencode config, session DB, caches. Never overwritten by an upgrade. */
    private val userDataPrefix = "root/"

    val isInstalled: Boolean
        get() = versionMarker.takeIf { it.exists() }?.readText()?.trim() == bundledVersion

    /**
     * Fresh install: wipe + extract. Upgrade (an older marker exists): extract over the existing
     * tree so system files (incl. the opencode binary) are replaced, while the user's data under
     * /root survives — the Zen free tier rejects outdated opencode builds, so binary bumps must
     * not cost the user their key, settings and sessions.
     */
    suspend fun installIfNeeded(onProgress: (entries: Int) -> Unit = {}) {
        if (isInstalled) return
        withContext(Dispatchers.IO) {
            val upgrade = versionMarker.exists()
            if (!upgrade) rootfsDir.deleteRecursively()
            rootfsDir.mkdirs()
            var count = 0
            context.assets.open("rootfs.tgz").buffered().let(::GZIPInputStream).let { gz ->
                TarArchiveInputStream(gz).use { tar ->
                    var entry: TarArchiveEntry? = tar.nextEntry
                    while (entry != null) {
                        extractEntry(tar, entry, upgrade)
                        if (++count % 100 == 0) onProgress(count)
                        entry = tar.nextEntry
                    }
                }
            }
            writeStaticConfigs()
            versionMarker.writeText(bundledVersion)
        }
    }

    private fun extractEntry(tar: TarArchiveInputStream, entry: TarArchiveEntry, upgrade: Boolean) {
        val target = File(rootfsDir, entry.name)
        // path traversal guard
        if (!target.canonicalPath.startsWith(rootfsDir.canonicalPath)) return
        if (upgrade && entry.name.removePrefix("./").startsWith(userDataPrefix) && target.exists()) return
        when {
            entry.isDirectory -> target.mkdirs()
            entry.isSymbolicLink -> {
                target.parentFile?.mkdirs()
                target.delete()
                runCatching { Os.symlink(entry.linkName, target.absolutePath) }
            }
            entry.isLink -> {
                target.parentFile?.mkdirs()
                target.delete()
                val existing = File(rootfsDir, entry.linkName)
                runCatching { Os.link(existing.absolutePath, target.absolutePath) }
            }
            else -> {
                target.parentFile?.mkdirs()
                // write-then-rename: an upgrade never truncates a file another process has mapped
                val tmp = File(target.parentFile, ".${target.name}.part")
                tmp.outputStream().use { tar.copyTo(it) }
                runCatching { Os.chmod(tmp.absolutePath, entry.mode) }
                runCatching { Os.rename(tmp.absolutePath, target.absolutePath) }
                    .onFailure { tmp.delete() }
            }
        }
    }

    /** Config the guest always needs on Android, regardless of what the tarball contained. */
    private fun writeStaticConfigs() {
        // Android has no /etc/resolv.conf; without this the guest has no DNS
        File(rootfsDir, "etc/resolv.conf").apply { parentFile?.mkdirs() }
            .writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        // FUSE /sdcard: no exec bits, no symlinks (TASK §4.3)
        File(rootfsDir, "etc/gitconfig")
            .writeText("[core]\n\tfileMode = false\n\tsymlinks = false\n[safe]\n\tdirectory = *\n")
    }

    /**
     * Configures the agent's provider credentials + default model by writing files the
     * running opencode reads (no interactive `auth login` needed):
     *  - auth.json: {"<providerId>":{"type":"api","key":"..."}}   (Zen id is "opencode")
     *  - opencode config: sets the default model to "<providerId>/<model>" so headless
     *    `serve` never has to prompt for a model.
     */
    fun writeAuth(providerId: String, apiKey: String, model: String) {
        val authFile = File(rootfsDir, "root/.local/share/opencode/auth.json")
        authFile.parentFile?.mkdirs()
        val key = jsonEscape(apiKey)
        authFile.writeText("""{"$providerId":{"type":"api","key":"$key"}}""")
        runCatching { Os.chmod(authFile.absolutePath, 0b110_000_000 /* 0600 */) }

        if (model.isNotBlank()) {
            updateConfig { it.put("model", "$providerId/$model") }
        }
    }

    /**
     * Sets ONLY the default model (no auth change) — the Zen API key is shared across all Zen
     * models, so switching the default model must not require re-entering the key (request 7).
     */
    fun writeModel(providerId: String, model: String) {
        if (model.isBlank()) return
        updateConfig { it.put("model", "$providerId/$model") }
    }

    /**
     * Points the agent's global config at a language instruction file (or removes it).
     * opencode reads `instructions` at startup, so this applies on the next agent (re)start.
     * The instruction also tells the model to follow the user's message language, which
     * handles RU questions even before the UI language was switched.
     */
    fun setLanguageInstruction(russian: Boolean) {
        val md = File(rootfsDir, "root/.config/opencode/language.md")
        if (russian) {
            md.parentFile?.mkdirs()
            md.writeText(
                "The user's interface language is Russian. Always write your responses in " +
                    "Russian (по-русски), regardless of the language of the user's message or of " +
                    "the files you read, unless the user explicitly asks you to use another " +
                    "language. Keep code, file paths, commands, and identifiers unchanged.\n",
            )
            updateConfig {
                it.put("instructions", org.json.JSONArray().put("/root/.config/opencode/language.md"))
            }
        } else {
            md.delete()
            updateConfig { it.remove("instructions") }
        }
    }

    /** Read-modify-write of the guest opencode.json so independent settings don't clobber each other. */
    private fun updateConfig(mutate: (org.json.JSONObject) -> Unit) {
        val cfg = File(rootfsDir, "root/.config/opencode/opencode.json")
        cfg.parentFile?.mkdirs()
        val o = runCatching { org.json.JSONObject(cfg.readText()) }
            .getOrDefault(org.json.JSONObject().put("\$schema", "https://opencode.ai/config.json"))
        mutate(o)
        cfg.writeText(o.toString())
    }

    private fun jsonEscape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
}
