package ir.localcast.tv

import android.content.Context
import android.system.Os
import java.io.File

/**
 * Android has no fontconfig setup of its own, so libass finds no font for Persian letters when the
 * subtitle's font lacks them. This writes a configuration that ends every font request with fonts
 * that do have them. It must run before libass is created.
 */
internal object AssFonts {
    // CI downloads Vazirmatn into "fonts"; DejaVu ships with the source in "subfonts"
    private val ASSET_DIRS = listOf("fonts", "subfonts")
    private val FALLBACKS = listOf("Vazirmatn", "Noto Naskh Arabic", "DejaVu Sans")

    fun install(context: Context) {
        try {
            val fontDir = File(context.filesDir, "subfonts").apply { mkdirs() }
            for (assetDir in ASSET_DIRS) {
                for (name in context.assets.list(assetDir).orEmpty()) {
                    if (!name.endsWith(".ttf", ignoreCase = true)) continue
                    val target = File(fontDir, name)
                    if (target.length() > 0L) continue
                    context.assets.open("$assetDir/$name").use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
            val cacheDir = File(context.cacheDir, "fontconfig").apply { mkdirs() }
            val fallbacks = FALLBACKS.joinToString("") { "<string>$it</string>" }
            val config = File(context.filesDir, "fonts.conf")
            config.writeText(
                """<?xml version="1.0"?>
<fontconfig>
  <dir>${fontDir.absolutePath}</dir>
  <dir>/system/fonts</dir>
  <dir>/product/fonts</dir>
  <cachedir>${cacheDir.absolutePath}</cachedir>
  <match target="pattern">
    <edit name="family" mode="append_last" binding="strong">$fallbacks</edit>
  </match>
</fontconfig>
"""
            )
            Os.setenv("FONTCONFIG_FILE", config.absolutePath, true)
        } catch (_: Exception) {
            // Without it libass still draws every script its own fonts cover
        }
    }
}
