package app.virgil.engine.audio

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import app.virgil.core.modelpack.PackManifest
import app.virgil.core.modelpack.PackSink
import app.virgil.core.modelpack.PackSource
import java.io.InputStream
import java.io.OutputStream

/**
 * Pasta escolhida pelo usuário no seletor do sistema (Storage Access Framework). Serve de origem e de destino de pacotes:
 * não precisa de permissão de armazenamento e funciona com cartão SD, USB e nuvem.
 */
class SafFolder(private val context: Context, val dir: DocumentFile) {
    constructor(context: Context, treeUri: Uri) : this(context, DocumentFile.fromTreeUri(context, treeUri) ?: error("Pasta inválida"))

    val name: String get() = dir.name ?: "pasta"

    /** Subpasta com este nome (criada se faltar). */
    fun child(name: String): SafFolder = SafFolder(context, dir.findFile(name)?.takeIf { it.isDirectory } ?: dir.createDirectory(name) ?: error("Não foi possível criar a pasta $name"))

    fun subfolders(): List<SafFolder> = dir.listFiles().filter { it.isDirectory }.map { SafFolder(context, it) }

    fun source(): PackSource = object : PackSource {
        override fun open(path: String): InputStream? = resolve(path)?.let { context.contentResolver.openInputStream(it.uri) }
        override fun list(): List<String> = dir.listFiles().filter { it.isFile }.mapNotNull { it.name }
    }

    fun sink(): PackSink = PackSink { path ->
        val parts = path.split('/')
        var parent = dir
        for (p in parts.dropLast(1)) parent = parent.findFile(p)?.takeIf { it.isDirectory } ?: parent.createDirectory(p) ?: error("Não foi possível criar $p")
        val leaf = parts.last()
        parent.findFile(leaf)?.delete()   // sobrescreve uma exportação anterior
        val file = parent.createFile("application/octet-stream", leaf) ?: error("Não foi possível criar $leaf")
        // O provedor pode acrescentar uma extensão ao nome; o que importa é o conteúdo e o nome lógico lido de volta pelo manifesto.
        context.contentResolver.openOutputStream(file.uri, "wt") ?: error("Não foi possível gravar $leaf")
    }

    fun readText(name: String): String? = resolve(name)?.let { f -> context.contentResolver.openInputStream(f.uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }

    fun hasManifest() = dir.findFile(PackManifest.FILE_NAME)?.isFile == true

    private fun resolve(path: String): DocumentFile? {
        var cur: DocumentFile = dir
        for (p in path.split('/')) cur = cur.findFile(p) ?: return null
        return cur.takeIf { it.isFile }
    }
}

/** [BackupRoot] sobre uma pasta do seletor do sistema. */
class SafBackupRoot(private val folder: SafFolder) : app.virgil.core.modelpack.BackupRoot {
    override fun sinkFor(folder: String): PackSink = this.folder.child(folder).sink()
    override fun packs(): List<Pair<String, PackSource>> {
        // Aceita tanto a pasta de backup (com subpastas de pacotes) quanto uma pasta de pacote isolada.
        if (folder.hasManifest()) return listOf(folder.name to folder.source())
        return folder.subfolders().filter { it.hasManifest() }.sortedBy { it.name }.map { it.name to it.source() }
    }
    override fun writeConfig(text: String) { folder.sink().create(app.virgil.core.modelpack.BackupConfig.FILE_NAME).use { it.write(text.toByteArray()) } }
    override fun readConfig(): String? = folder.readText(app.virgil.core.modelpack.BackupConfig.FILE_NAME)
}
