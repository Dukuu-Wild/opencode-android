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
    private val bundledVersion = "1" // opencode 1.17.17 + alpine + git + libstdc++/libgcc

    val isInstalled: Boolean
        get() = versionMarker.takeIf { it.exists() }?.readText()?.trim() == bundledVersion

    suspend fun installIfNeeded(onProgress: (entries: Int) -> Unit = {}) {
        if (isInstalled) return
        withContext(Dispatchers.IO) {
            rootfsDir.deleteRecursively()
            rootfsDir.mkdirs()
            var count = 0
            context.assets.open("rootfs.tgz").buffered().let(::GZIPInputStream).let { gz ->
                TarArchiveInputStream(gz).use { tar ->
                    var entry: TarArchiveEntry? = tar.nextEntry
                    while (entry != null) {
                        extractEntry(tar, entry)
                        if (++count % 100 == 0) onProgress(count)
                        entry = tar.nextEntry
                    }
                }
            }
            writeStaticConfigs()
            versionMarker.writeText(bundledVersion)
        }
    }

    private fun extractEntry(tar: TarArchiveInputStream, entry: TarArchiveEntry) {
        val target = File(rootfsDir, entry.name)
        // path traversal guard
        if (!target.canonicalPath.startsWith(rootfsDir.canonicalPath)) return
        when {
            entry.isDirectory -> target.mkdirs()
            entry.isSymbolicLink -> {
                target.parentFile?.mkdirs()
                target.delete()
                runCatching { Os.symlink(entry.linkName, target.absolutePath) }
            }
            entry.isLink -> {
                target.parentFile?.mkdirs()
                val existing = File(rootfsDir, entry.linkName)
                runCatching { Os.link(existing.absolutePath, target.absolutePath) }
            }
            else -> {
                target.parentFile?.mkdirs()
                target.outputStream().use { tar.copyTo(it) }
                runCatching { Os.chmod(target.absolutePath, entry.mode) }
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
            val cfg = File(rootfsDir, "root/.config/opencode/opencode.json")
            cfg.parentFile?.mkdirs()
            cfg.writeText("""{"${'$'}schema":"https://opencode.ai/config.json","model":"$providerId/$model"}""")
        }
    }

    private fun jsonEscape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
}
