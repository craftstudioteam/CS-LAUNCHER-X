package pro.cslauncher.app.files

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Point
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import pro.cslauncher.app.BuildConfig
import pro.cslauncher.app.R
import java.io.File
import java.io.FileNotFoundException

/**
 * Shows the launcher's game folder as "CS Launcher X" in the phone's Files app (the system document browser) and in
 * every "pick a file" dialog, like a storage device. Since Android 11 file managers cannot open Android/data, so
 * without this there is no way to copy mods, worlds, resource packs or screenshots in and out.
 *
 * Exposes `Android/data/<package>/files/minecraft` (versions, instances, mods, worlds, logs …) with full read/write:
 * create, rename, move, copy, delete and search. `launcher-config` (accounts, friends) is never listed and
 * cannot be opened through here. Only the system document UI can bind (android.permission.MANAGE_DOCUMENTS).
 *
 * Document ids are `cs:` + the path relative to the root with `/` separators; every id is resolved to a canonical
 * path that must stay inside the root, so `..` or symlinks can never reach other app files.
 */
class CsDocumentsProvider : DocumentsProvider() {

    override fun onCreate(): Boolean = true

    // Providers start before Application.onCreate, so the folder is derived here rather than from Services.
    @Volatile private var rootCache: File? = null
    private fun rootDir(): File {
        rootCache?.let { if (it.isDirectory) return it }
        val ctx = context ?: throw FileNotFoundException("No context")
        return File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "minecraft").also { it.mkdirs() }.canonicalFile.also { rootCache = it }
    }

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: ROOT_COLUMNS)
        val root = rootDir()
        c.newRow().apply {
            add(Root.COLUMN_ROOT_ID, ROOT_ID)
            add(Root.COLUMN_DOCUMENT_ID, ROOT_DOC)
            add(Root.COLUMN_TITLE, context!!.getString(R.string.app_name))
            add(Root.COLUMN_SUMMARY, "Minecraft files: mods, worlds, packs")
            add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
            add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD or Root.FLAG_SUPPORTS_SEARCH or Root.FLAG_LOCAL_ONLY)
            add(Root.COLUMN_MIME_TYPES, "*/*")
            add(Root.COLUMN_AVAILABLE_BYTES, root.usableSpace)
        }
        return c
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: DOC_COLUMNS).also { addRow(it, documentId, fileFor(documentId)) }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        val dir = fileFor(parentDocumentId)
        val c = MatrixCursor(projection ?: DOC_COLUMNS)
        dir.listFiles().orEmpty().filterNot { isHidden(it) }.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
            .forEach { addRow(c, idFor(it), it) }
        c.setNotificationUri(context!!.contentResolver, DocumentsContract.buildChildDocumentsUri(AUTHORITY, parentDocumentId))
        return c
    }

    override fun querySearchDocuments(rootId: String, query: String, projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: DOC_COLUMNS)
        val q = query.trim().lowercase()
        if (q.isEmpty()) return c
        val root = rootDir()
        root.walkTopDown().maxDepth(12).onEnter { !DocumentIds.isHidden(root.path, it.path) }
            .filter { it != root && it.name.lowercase().contains(q) && !DocumentIds.isHidden(root.path, it.path) }
            .take(MAX_SEARCH)
            .forEach { f -> runCatching { addRow(c, DocumentIds.idFor(root.path, f.path), f) } }
        return c
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = runCatching {
        val parent = fileFor(parentDocumentId).canonicalFile; val child = fileFor(documentId).canonicalFile
        child.path.startsWith(parent.path + File.separator)
    }.getOrDefault(false)

    override fun getDocumentType(documentId: String): String = mimeOf(fileFor(documentId))

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val f = fileFor(documentId)
        if (f.isDirectory) throw FileNotFoundException("$documentId is a folder")
        val pfdMode = ParcelFileDescriptor.parseMode(mode)
        val writes = mode.contains('w') || mode.contains('a') || mode.contains('t')
        if (!writes) return ParcelFileDescriptor.open(f, pfdMode)
        f.parentFile?.mkdirs()
        // Tell the Files app the folder changed once the writer closes the file (new size / date).
        return ParcelFileDescriptor.open(f, pfdMode, Handler(Looper.getMainLooper())) { notifyParent(f) }
    }

    override fun openDocumentThumbnail(documentId: String, sizeHint: Point?, signal: CancellationSignal?): AssetFileDescriptor {
        val f = fileFor(documentId)
        val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        return AssetFileDescriptor(pfd, 0, f.length())
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val dir = fileFor(parentDocumentId)
        if (!dir.isDirectory) throw FileNotFoundException("$parentDocumentId is not a folder")
        val target = uniqueChild(dir, safeName(displayName), mimeType != Document.MIME_TYPE_DIR)
        checkInside(target)
        val ok = if (mimeType == Document.MIME_TYPE_DIR) target.mkdirs() else runCatching { target.createNewFile() }.getOrDefault(false)
        if (!ok) throw FileNotFoundException("Could not create ${target.name}")
        notifyDir(dir)
        return idFor(target)
    }

    override fun deleteDocument(documentId: String) {
        val f = fileFor(documentId)
        if (f == rootDir()) throw FileNotFoundException("The root folder cannot be deleted")
        if (!f.deleteRecursively()) throw FileNotFoundException("Could not delete ${f.name}")
        notifyParent(f)
    }

    override fun removeDocument(documentId: String, parentDocumentId: String) = deleteDocument(documentId)

    override fun renameDocument(documentId: String, displayName: String): String {
        val f = fileFor(documentId)
        if (f == rootDir()) throw FileNotFoundException("The root folder cannot be renamed")
        val target = File(f.parentFile, safeName(displayName))
        checkInside(target)
        if (target.exists()) throw FileNotFoundException("${target.name} already exists")
        if (!f.renameTo(target)) throw FileNotFoundException("Could not rename ${f.name}")
        notifyParent(f)
        return idFor(target)
    }

    override fun moveDocument(sourceDocumentId: String, sourceParentDocumentId: String, targetParentDocumentId: String): String {
        val f = fileFor(sourceDocumentId); val dest = fileFor(targetParentDocumentId)
        if (!dest.isDirectory) throw FileNotFoundException("Target is not a folder")
        val target = uniqueChild(dest, f.name, f.isFile)
        checkInside(target)
        if (target.canonicalPath.startsWith(f.canonicalPath + File.separator)) throw FileNotFoundException("A folder cannot be moved into itself")
        if (!f.renameTo(target)) { f.copyRecursively(target, overwrite = false); f.deleteRecursively() }
        notifyParent(f); notifyDir(dest)
        return idFor(target)
    }

    override fun copyDocument(sourceDocumentId: String, targetParentDocumentId: String): String {
        val f = fileFor(sourceDocumentId); val dest = fileFor(targetParentDocumentId)
        if (!dest.isDirectory) throw FileNotFoundException("Target is not a folder")
        val target = uniqueChild(dest, f.name, f.isFile)
        checkInside(target)
        if (target.canonicalPath.startsWith(f.canonicalPath + File.separator)) throw FileNotFoundException("A folder cannot be copied into itself")
        f.copyRecursively(target, overwrite = false)
        notifyDir(dest)
        return idFor(target)
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private fun addRow(c: MatrixCursor, id: String, f: File) {
        if (!f.exists()) throw FileNotFoundException("Missing: $id")
        val isRoot = id == ROOT_DOC
        var flags = 0
        if (f.isDirectory) flags = flags or Document.FLAG_DIR_SUPPORTS_CREATE
        else flags = flags or Document.FLAG_SUPPORTS_WRITE
        if (!isRoot) flags = flags or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME or Document.FLAG_SUPPORTS_MOVE or
            Document.FLAG_SUPPORTS_COPY or Document.FLAG_SUPPORTS_REMOVE
        val mime = mimeOf(f)
        if (mime.startsWith("image/") && f.length() in 1..THUMB_MAX) flags = flags or Document.FLAG_SUPPORTS_THUMBNAIL
        c.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, id)
            add(Document.COLUMN_DISPLAY_NAME, if (isRoot) context!!.getString(R.string.app_name) else f.name)
            add(Document.COLUMN_SIZE, if (f.isDirectory) null else f.length())
            add(Document.COLUMN_MIME_TYPE, mime)
            add(Document.COLUMN_LAST_MODIFIED, f.lastModified())
            add(Document.COLUMN_FLAGS, flags)
        }
    }

    /** Resolves an id to a file inside the root, refusing anything outside it or hidden. */
    private fun fileFor(documentId: String): File {
        val rel = DocumentIds.relativePath(documentId) ?: throw FileNotFoundException("Unknown document $documentId")
        val root = rootDir()
        val f = if (rel.isEmpty()) root else File(root, rel)
        checkInside(f)
        if (isHidden(f)) throw FileNotFoundException("Not available")
        return f
    }

    private fun checkInside(f: File) {
        val root = rootDir().canonicalPath
        val p = f.canonicalPath
        if (p != root && !p.startsWith(root + File.separator)) throw FileNotFoundException("Outside the launcher folder")
    }

    private fun idFor(f: File): String = DocumentIds.idFor(rootDir().canonicalPath, f.canonicalPath)
    private fun isHidden(f: File): Boolean = DocumentIds.isHidden(rootDir().canonicalPath, f.canonicalPath)

    private fun uniqueChild(dir: File, name: String, isFile: Boolean): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val dot = if (isFile) name.lastIndexOf('.').takeIf { it > 0 } else null
        val base = dot?.let { name.substring(0, it) } ?: name
        val ext = dot?.let { name.substring(it) } ?: ""
        var i = 1
        while (f.exists()) f = File(dir, "$base ($i)$ext").also { i++ }
        return f
    }

    private fun safeName(n: String): String {
        val s = n.replace('/', '_').replace('\u0000', '_').trim()
        if (s.isEmpty() || s == "." || s == "..") throw FileNotFoundException("Invalid name")
        return s
    }

    private fun notifyParent(f: File) { f.parentFile?.let { notifyDir(it) } }
    private fun notifyDir(dir: File) {
        runCatching { context?.contentResolver?.notifyChange(DocumentsContract.buildChildDocumentsUri(AUTHORITY, idFor(dir)), null) }
    }

    companion object {
        val AUTHORITY = "${BuildConfig.APPLICATION_ID}.documents"
        const val ROOT_ID = "cs"
        const val ROOT_DOC = DocumentIds.PREFIX
        private const val MAX_SEARCH = 200
        private const val THUMB_MAX = 16L * 1024 * 1024
        private val ROOT_COLUMNS = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_ICON,
            Root.COLUMN_FLAGS, Root.COLUMN_MIME_TYPES, Root.COLUMN_AVAILABLE_BYTES)
        private val DOC_COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)

        fun mimeOf(f: File): String {
            if (f.isDirectory) return Document.MIME_TYPE_DIR
            return DocumentIds.mimeForName(f.name) { ext -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) }
        }

        /** Opens the system Files app on this root. Returns false when no installed app can show it. */
        fun openInFiles(ctx: Context): Boolean {
            val dirUri = DocumentsContract.buildDocumentUri(AUTHORITY, ROOT_DOC)
            val attempts = listOf(
                Intent(Intent.ACTION_VIEW).setDataAndType(dirUri, Document.MIME_TYPE_DIR),
                Intent(Intent.ACTION_VIEW).setDataAndType(DocumentsContract.buildRootUri(AUTHORITY, ROOT_ID), "vnd.android.document/root"),
            )
            for (i in attempts) {
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                try { ctx.startActivity(i); return true } catch (_: ActivityNotFoundException) { } catch (_: SecurityException) { }
            }
            return false
        }
    }
}

/** Pure id/path rules of [CsDocumentsProvider] (unit tested without Android). */
object DocumentIds {
    const val PREFIX = "cs:"
    /** Top-level folders that never appear in the Files app: accounts and friends live there. */
    val HIDDEN_TOP = setOf("launcher-config")

    /** The relative path of an id, or null when the id is not ours or tries to climb out ("..", absolute, NUL). */
    fun relativePath(id: String): String? {
        if (!id.startsWith(PREFIX)) return null
        val rel = id.removePrefix(PREFIX).trim('/')
        if (rel.isEmpty()) return ""
        if (rel.contains('\u0000') || rel.contains('\\')) return null
        val parts = rel.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        return parts.joinToString("/")
    }

    fun idFor(rootCanonical: String, fileCanonical: String): String {
        if (fileCanonical == rootCanonical) return PREFIX
        require(fileCanonical.startsWith("$rootCanonical/")) { "Outside the root" }
        return PREFIX + fileCanonical.removePrefix("$rootCanonical/")
    }

    fun isHidden(rootCanonical: String, fileCanonical: String): Boolean {
        if (fileCanonical == rootCanonical || !fileCanonical.startsWith("$rootCanonical/")) return false
        val top = fileCanonical.removePrefix("$rootCanonical/").substringBefore('/')
        return top in HIDDEN_TOP
    }

    fun mimeForName(name: String, lookup: (String) -> String?): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jar" -> "application/java-archive"
            "zip", "mcpack", "mrpack" -> "application/zip"
            "json", "mcmeta" -> "application/json"
            "log", "txt", "properties", "toml", "cfg", "conf", "ini", "lang", "options" -> "text/plain"
            "nbt", "dat", "mca", "dat_old" -> "application/octet-stream"
            "" -> "application/octet-stream"
            else -> lookup(ext) ?: "application/octet-stream"
        }
    }
}
