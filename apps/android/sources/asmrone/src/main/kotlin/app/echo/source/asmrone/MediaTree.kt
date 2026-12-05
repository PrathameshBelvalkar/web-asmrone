package app.echo.source.asmrone

/**
 * The media tree of one work (asmr.one `/tracks/{id}`, `extension/asmrone/media-tree/tree.ts`). Mutable on purpose:
 * titles are translated in place, as the Kotlin extension does.
 */
public data class FolderWork(val id: Int, val source_id: String, val source_type: String)

public data class FileFields(
    val hash: String,
    val work: FolderWork,
    val workTitle: String,
    val mediaStreamUrl: String,
    val mediaDownloadUrl: String,
    val size: Double,
)

public sealed class MediaNode(title: String, untranslatedTitle: String = title) {
    public var title: String = title

    /** The title before translation: used for matching and as the category id. */
    public var untranslatedTitle: String = untranslatedTitle
}

public class FolderNode(title: String, public var children: MutableList<MediaNode>, untranslatedTitle: String = title) :
    MediaNode(title, untranslatedTitle)

public sealed class FileNode(title: String, public val file: FileFields, untranslatedTitle: String) : MediaNode(title, untranslatedTitle) {
    public val hash: String get() = file.hash
    public val mediaStreamUrl: String get() = file.mediaStreamUrl
    public val mediaDownloadUrl: String get() = file.mediaDownloadUrl
}

public class AudioNode(
    title: String,
    file: FileFields,
    public val streamLowQualityUrl: String?,
    /** Seconds. */
    public val duration: Double,
    untranslatedTitle: String = title,
) : FileNode(title, file, untranslatedTitle)

public class TextNode(title: String, file: FileFields, public val duration: Double?, untranslatedTitle: String = title) :
    FileNode(title, file, untranslatedTitle)

public class ImageNode(title: String, file: FileFields, untranslatedTitle: String = title) : FileNode(title, file, untranslatedTitle)

public class OtherNode(title: String, file: FileFields, untranslatedTitle: String = title) : FileNode(title, file, untranslatedTitle)

public object MediaTree {
    /** The folder at [path] ("a/b"), or the last valid ancestor. */
    public fun getFolder(root: FolderNode, path: String): FolderNode {
        var current = root
        for (element in path.split("/")) {
            current = current.children.firstOrNull { it is FolderNode && it.title == element } as? FolderNode ?: break
        }
        return current
    }

    /** Titles of audio and folder nodes, depth-first (folder title, then its children). */
    public fun getAllTitles(node: FolderNode): List<String> = node.children.flatMap { item ->
        when (item) {
            is AudioNode -> listOf(item.title)
            is FolderNode -> listOf(item.title) + getAllTitles(item)
            else -> emptyList()
        }
    }

    /** A deep copy for cache reuse; titles and untranslated titles are both kept. */
    public fun deepCopy(node: FolderNode): FolderNode = FolderNode(
        node.title,
        node.children.map { c ->
            when (c) {
                is FolderNode -> deepCopy(c)
                is AudioNode -> AudioNode(c.title, c.file, c.streamLowQualityUrl, c.duration, c.untranslatedTitle)
                is TextNode -> TextNode(c.title, c.file, c.duration, c.untranslatedTitle)
                is ImageNode -> ImageNode(c.title, c.file, c.untranslatedTitle)
                is OtherNode -> OtherNode(c.title, c.file, c.untranslatedTitle)
            }
        }.toMutableList(),
        node.untranslatedTitle,
    )

    public fun getAllAudioFiles(node: FolderNode, recursively: Boolean): List<AudioNode> {
        val result = mutableListOf<AudioNode>()
        for (item in node.children) {
            if (item is AudioNode) {
                result += item
            } else if (item is FolderNode && recursively) {
                result += item.children.filterIsInstance<AudioNode>()
                for (sub in item.children) if (sub is FolderNode) result += getAllAudioFiles(sub, true)
            }
        }
        return result
    }

    /** Every folder with audio directly in it, depth first, with its path to show ("MP3 / no SE"). */
    public fun audioFolders(node: FolderNode, path: List<String> = emptyList()): List<Pair<String, FolderNode>> {
        val here = if (node.children.any { it is AudioNode }) listOf(path.joinToString(" / ") to node) else emptyList()
        return here + node.children.filterIsInstance<FolderNode>().flatMap { audioFolders(it, path + it.title) }
    }

    /** Path of the folder named "mp3" with the most direct audio, else the folder with the most audio. */
    public fun findMainAudioFolder(root: FolderNode): String? {
        val mp3Paths = findAllFoldersWithTitle(root, "mp3")
        if (mp3Paths.isNotEmpty()) {
            var best: Pair<String, Int>? = null
            for (path in mp3Paths) {
                val count = getAllAudioFiles(getFolder(root, path), false).size
                if (count > 0 && (best == null || count > best.second)) best = path to count
            }
            if (best != null) return best.first
        }
        return findFolderWithMostAudioFiles(root, "").first
    }

    public fun findAllFoldersWithTitle(node: FolderNode, title: String, currentPath: String = ""): List<String> {
        val result = mutableListOf<String>()
        for (item in node.children) {
            if (item !is FolderNode) continue
            val itemPath = if (currentPath.isEmpty()) item.title else "$currentPath/${item.title}"
            if (item.title.lowercase() == title.lowercase()) {
                result += itemPath
            } else {
                result += findAllFoldersWithTitle(item, title, itemPath)
            }
        }
        return result
    }

    public fun findFolderWithMostAudioFiles(node: FolderNode, currentPath: String): Pair<String?, Int> {
        var maxCount = 0
        var maxPath: String? = null
        val direct = getAllAudioFiles(node, false).size
        if (direct > 0) {
            maxCount = direct
            maxPath = currentPath
        }
        for (item in node.children) {
            if (item !is FolderNode) continue
            val itemPath = if (currentPath.isEmpty()) item.title else "$currentPath/${item.title}"
            val (path, count) = findFolderWithMostAudioFiles(item, itemPath)
            if (path != null && count > maxCount) {
                maxCount = count
                maxPath = path
            }
        }
        return maxPath to maxCount
    }

    /** The folder directly containing the audio node with [hash]. */
    public fun findFolderWithAudio(node: FolderNode, hash: String): FolderNode? {
        for (item in node.children) {
            if (item is AudioNode && item.hash == hash) return node
            if (item is FolderNode) findFolderWithAudio(item, hash)?.let { return it }
        }
        return null
    }

    /** First node (any type) whose title or untranslated title equals [title]. Depth-first. */
    public fun findFile(node: FolderNode, title: String): MediaNode? {
        for (item in node.children) {
            if (item.title == title || item.untranslatedTitle == title) return item
            if (item is FolderNode) findFile(item, title)?.let { return it }
        }
        return null
    }

    /** Applies a title translation map to audio and folder titles (not text, image or other). */
    public fun applyTranslations(node: FolderNode, translations: Map<String, String>) {
        for (item in node.children) {
            if (item is AudioNode) {
                item.title = translations[item.title] ?: item.title
            } else if (item is FolderNode) {
                item.title = translations[item.title] ?: item.title
                applyTranslations(item, translations)
            }
        }
    }
}
