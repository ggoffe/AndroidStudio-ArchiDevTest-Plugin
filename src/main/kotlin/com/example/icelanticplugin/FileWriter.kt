package com.example.icelanticplugin

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import java.io.File
import java.nio.file.Path
import kotlin.io.path.createDirectories

/**
 * Parse les blocs === FILE: chemin/Fichier.kt === du code généré
 * et écrit les fichiers directement dans src/main/java/ du projet Android.
 */
class FileWriter(private val project: Project) {

    data class WriteResult(
        val written: List<String>,
        val errors: List<String>,
    )

    private val fileBlockPattern = Regex(
        """=== FILE:\s*(.+?)\s*===\s*\n(.*?)(?====\s*END FILE\s*===|=== FILE:|\Z)""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )

    fun writeFiles(code: String): WriteResult {
        val projectBase = project.basePath ?: return WriteResult(
            emptyList(), listOf("Projet non sauvegardé")
        )

        val srcMain = findSrcMain(projectBase) ?: run {
            // Crée la structure si elle n'existe pas encore
            val defaultPath = "$projectBase/app/src/main/java"
            File(defaultPath).mkdirs()
            defaultPath
        }

        val written = mutableListOf<String>()
        val errors = mutableListOf<String>()

        val blocks = fileBlockPattern.findAll(code)
        if (!blocks.any()) {
            errors.add("Aucun bloc === FILE === trouvé dans le code.")
            return WriteResult(written, errors)
        }

        WriteAction.runAndWait<Exception> {
            fileBlockPattern.findAll(code).forEach { match ->
                val relativePath = match.groupValues[1].trim()
                val content = match.groupValues[2].trim()

                try {
                    val targetFile = File("$srcMain/$relativePath")
                    targetFile.parentFile.mkdirs()
                    targetFile.writeText(content, Charsets.UTF_8)

                    // Rafraîchit le VFS d'IntelliJ pour que le fichier apparaisse
                    LocalFileSystem.getInstance().refreshAndFindFileByPath(targetFile.absolutePath)
                        ?.let { VfsUtil.markDirtyAndRefresh(false, false, false, it) }

                    written.add(relativePath)
                } catch (e: Exception) {
                    errors.add("$relativePath : ${e.message}")
                }
            }
        }

        return WriteResult(written, errors)
    }

    fun openInEditor(relativePath: String) {
        val projectBase = project.basePath ?: return
        val srcMain = findSrcMain(projectBase) ?: return
        val file = File("$srcMain/$relativePath")
        if (!file.exists()) return

        val vf = LocalFileSystem.getInstance().findFileByPath(file.absolutePath) ?: return
        FileEditorManager.getInstance(project).openFile(vf, true)
    }

    private fun findSrcMain(projectBase: String): String? {
        val candidates = listOf(
            "$projectBase/app/src/main/java",
            "$projectBase/src/main/java",
        )
        return candidates.firstOrNull { File(it).exists() }
    }
}
