package com.bangprint.t02.printer

import android.content.Context
import android.graphics.Typeface
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** 字体条目:family=系统字体族名(path=null)或 path=字体文件路径(family=null) */
data class FontEntry(
    val label: String,
    val family: String? = null,
    val path: String? = null
)

/** 下拉菜单用字体选项:systemIndex=TextLayout.FONTS 索引(系统字体)或 path=字体文件 */
data class FontOption(
    val label: String,
    val systemIndex: Int? = null,
    val path: String? = null
)

/**
 * 字体扫描与加载:
 * 1. 系统内置字体族(TextLayout.FONTS,9 款)
 * 2. /system/fonts 下全部字体文件
 * 3. /sdcard/Fonts(用户放置的字体;Android 11+ 分区存储下 File API 不可见,属平台限制)
 * 4. 应用私有目录 filesDir/fonts(通过系统文件选择器添加的字体复制于此)
 */
object FontLibrary {

    private val tfCache = ConcurrentHashMap<String, Typeface>()

    /** 系统内置字体族 */
    fun systemFamilies(): List<FontEntry> =
        TextLayout.FONTS.map { (label, family) -> FontEntry(label, family) }

    /** 扫描 /system/fonts 下的字体文件 */
    fun scanSystemFontFiles(): List<FontEntry> =
        scanDir(File("/system/fonts"))

    /** 扫描用户字体目录(如 /sdcard/Fonts) */
    fun scanExternalFonts(dir: File): List<FontEntry> =
        scanDir(dir)

    /** 扫描应用私有字体目录(SAF 添加的字体) */
    fun scanAppFonts(context: Context): List<FontEntry> =
        scanDir(File(context.filesDir, "fonts"))

    /**
     * 扫描 SAF 授权目录(如 /sdcard/Fonts)下的字体文件:
     * 通过 DocumentFile 读取 content:// tree URI,将 ttf/otf/ttc **复制到应用私有目录**
     * (Typeface 只能按路径加载),返回复制后的条目。
     */
    fun scanDocumentFonts(context: Context, treeUri: android.net.Uri): List<FontEntry> {
        val root = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, treeUri)
            ?: return emptyList()
        val dir = File(context.filesDir, "fonts").apply { mkdirs() }
        val out = mutableListOf<FontEntry>()
        for (f in root.listFiles()) {
            if (!f.isFile || f.name == null) continue
            val name = f.name!!
            if (!name.endsWith(".ttf", true) && !name.endsWith(".otf", true) && !name.endsWith(".ttc", true)) {
                continue
            }
            try {
                val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val dst = File(dir, safeName)
                // 已复制且大小一致则跳过(增量)
                val needCopy = !dst.exists() || dst.length() != f.length()
                if (needCopy) {
                    context.contentResolver.openInputStream(f.uri)?.use { input ->
                        dst.outputStream().use { output -> input.copyTo(output) }
                    }
                }
                if (dst.exists() && dst.length() > 0) {
                    out.add(FontEntry(label = dst.nameWithoutExtension, path = dst.absolutePath))
                }
            } catch (e: Exception) {
                // 单个文件失败不影响其余
            }
        }
        return out.sortedBy { it.label.lowercase() }
    }

    /** 加载 Typeface(文件带缓存;文件损坏时回退系统默认) */
    fun typefaceOf(option: FontOption): Typeface {
        return if (option.path != null) {
            try {
                tfCache.getOrPut(option.path) { Typeface.createFromFile(option.path) }
            } catch (e: Exception) {
                Typeface.DEFAULT
            }
        } else {
            Typeface.DEFAULT
        }
    }

    /** 加载字体族(TextLayout.FONTS 索引) */
    fun typefaceOf(systemIndex: Int): Typeface {
        val family = TextLayout.FONTS.getOrElse(systemIndex) { TextLayout.FONTS[0] }.second
        return if (family == null) Typeface.DEFAULT else Typeface.create(family, Typeface.NORMAL)
    }

    private fun scanDir(dir: File): List<FontEntry> {
        if (!dir.isDirectory) return emptyList()
        val files = dir.listFiles { f ->
            f.isFile && (f.extension.equals("ttf", true) ||
                f.extension.equals("otf", true) ||
                f.extension.equals("ttc", true))
        } ?: return emptyList()
        return files.sortedBy { it.name.lowercase() }
            .map { f -> FontEntry(label = f.nameWithoutExtension, path = f.absolutePath) }
    }
}
