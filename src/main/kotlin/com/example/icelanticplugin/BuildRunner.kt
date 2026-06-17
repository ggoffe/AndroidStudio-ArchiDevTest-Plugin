package com.example.icelanticplugin

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project

/**
 * Lance ./gradlew assembleDebug dans le projet Android
 * et retourne les lignes du log de build au callback.
 *
 * Les erreurs de compilation sont détectées et renvoyées
 * pour être affichées en rouge dans le Tool Window.
 * Dans une version avancée, on pourrait aussi utiliser
 * l'API GradleExecutionHelper d'IntelliJ pour une intégration plus profonde.
 */
class BuildRunner(private val project: Project) {

    fun runBuild(onOutput: (List<String>) -> Unit) {
        ApplicationManager.getApplication().executeOnPooledThread {
            val projectBase = project.basePath ?: run {
                onOutput(listOf("❌ Projet non sauvegardé."))
                return@executeOnPooledThread
            }

            val gradlew = findGradlew(projectBase) ?: run {
                onOutput(listOf("⚠️  gradlew non trouvé dans $projectBase — build ignoré."))
                return@executeOnPooledThread
            }

            try {
                val process = ProcessBuilder(gradlew, "assembleDebug", "--daemon")
                    .directory(java.io.File(projectBase))
                    .redirectErrorStream(true)
                    .start()

                val lines = mutableListOf<String>()
                process.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                    lines.add(line)
                }
                process.waitFor()

                // Filtre les lignes pertinentes (erreurs, warnings, BUILD SUCCESS/FAILED)
                val relevant = lines.filter { line ->
                    line.contains("error:", ignoreCase = true) ||
                    line.contains("warning:", ignoreCase = true) ||
                    line.contains("BUILD") ||
                    line.contains("FAILURE") ||
                    line.contains("Exception")
                }.take(30)

                onOutput(relevant.ifEmpty { listOf("Build terminé (aucune erreur détectée).") })

            } catch (e: Exception) {
                onOutput(listOf("Erreur lors du build : ${e.message}"))
            }
        }
    }

    private fun findGradlew(projectBase: String): String? {
        val gradlewFile = java.io.File("$projectBase/gradlew")
        if (gradlewFile.exists()) {
            gradlewFile.setExecutable(true)
            return gradlewFile.absolutePath
        }
        return null
    }
}
