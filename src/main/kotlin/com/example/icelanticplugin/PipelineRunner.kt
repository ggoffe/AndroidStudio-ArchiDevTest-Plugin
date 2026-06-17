package com.example.icelanticplugin

import com.intellij.openapi.project.Project
import kotlinx.serialization.json.*
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Lance le pipeline Python en subprocess et streame les logs vers le Tool Window.
 * Lit également le fichier output/qa_report_v*.json pour alimenter le rapport QA.
 */
class PipelineRunner(
    private val project: Project,
    private val description: String,
    private val maxIterations: Int,
    private val resume: Boolean,
    private val onLog: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onQaReport: (QaReport) -> Unit,
    private val onCodeReady: (String) -> Unit,
    private val onComplete: () -> Unit,
) {
    private var thread: Thread? = null

    fun start() {
        thread = Thread(::run, "IcelandicTutor-Pipeline")
        thread!!.isDaemon = true
        thread!!.start()
    }

    fun cancel() {
        thread?.interrupt()
    }

    private fun run() {
        try {
            val projectBase = project.basePath ?: run {
                onError("Projet non sauvegardé — impossible de trouver le chemin du projet.")
                onComplete()
                return
            }

            // Cherche le pipeline dans le répertoire du projet ou à côté
            val pipelineScript = findPipelineScript(projectBase)
            if (pipelineScript == null) {
                onError("pipeline_robust.py introuvable.")
                onError("Attendu dans : $projectBase/pipeline/ ou $projectBase/../pipeline/")
                onError("Téléchargez le pipeline et placez-le dans l'un de ces répertoires.")
                onComplete()
                return
            }

            val pythonCmd = findPython()
            onLog("Python : $pythonCmd")
            onLog("Pipeline : $pipelineScript")
            onLog("─".repeat(50))

            val cmd = mutableListOf(
                pythonCmd, pipelineScript,
                "--max-iterations", maxIterations.toString(),
                "--description", description
            )
            if (resume) cmd.add("--resume")

            val pb = ProcessBuilder(cmd)
                .directory(java.io.File(pipelineScript).parentFile)
                .redirectErrorStream(true)

            // Transmet la clé API depuis les variables d'environnement du système
            val apiKey = System.getenv("ANTHROPIC_API_KEY")
            if (!apiKey.isNullOrBlank()) {
                pb.environment()["ANTHROPIC_API_KEY"] = apiKey
            } else {
                onError("⚠️  ANTHROPIC_API_KEY non définie dans l'environnement système.")
                onError("   Définissez-la dans votre shell avant de lancer Android Studio.")
            }

            val process = pb.start()
            val reader = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8))

            var line: String?
            while (reader.readLine().also { line = it } != null) {
                if (Thread.currentThread().isInterrupted) {
                    process.destroyForcibly()
                    break
                }
                onLog(line!!)
            }

            process.waitFor()
            onLog("─".repeat(50))

            // Lit le dernier rapport QA généré
            val outputDir = java.io.File(pipelineScript).parentFile.resolve("output")
            val qaFiles = outputDir.listFiles { f -> f.name.startsWith("qa_report_v") && f.name.endsWith(".json") }
            val latestQa = qaFiles?.maxByOrNull { it.name }
            if (latestQa != null) {
                try {
                    val report = parseQaReport(latestQa.readText())
                    onQaReport(report)
                } catch (e: Exception) {
                    onError("Impossible de lire le rapport QA : ${e.message}")
                }
            }

            // Lit le code final
            val finalCode = outputDir.resolve("code_final.txt")
            if (finalCode.exists()) {
                onCodeReady(finalCode.readText())
                onLog("✅ Code final disponible — cliquez sur \"Écrire les fichiers\"")
            } else {
                onError("code_final.txt introuvable dans output/")
            }

        } catch (e: InterruptedException) {
            onLog("Pipeline interrompu.")
        } catch (e: Exception) {
            onError("Erreur inattendue : ${e.message}")
            e.printStackTrace()
        } finally {
            onComplete()
        }
    }

    private fun findPipelineScript(projectBase: String): String? {
        val candidates = listOf(
            "$projectBase/pipeline/pipeline_requirements.py",
            "$projectBase/../pipeline/pipeline_requirements.py",
            "$projectBase/pipeline_requirements.py",
        )
        return candidates.firstOrNull { java.io.File(it).exists() }
    }

    private fun findPython(): String {
        for (cmd in listOf("python3", "python")) {
            try {
                val result = ProcessBuilder(cmd, "--version").start()
                if (result.waitFor() == 0) return cmd
            } catch (_: Exception) {}
        }
        return "python3"
    }

    private fun parseQaReport(json: String): QaReport {
        val root = Json.parseToJsonElement(json).jsonObject
        val scoresDetail = root["scores_detail"]?.jsonObject?.let { sd ->
            mapOf(
                "structure" to (sd["structure"]?.jsonPrimitive?.int ?: 0),
                "tests"     to (sd["tests"]?.jsonPrimitive?.int ?: 0),
                "llm"       to (sd["llm"]?.jsonPrimitive?.int ?: 0),
            )
        } ?: mapOf("structure" to 0, "tests" to 0, "llm" to 0)

        val issues = root["issues"]?.jsonArray?.map { el ->
            val o = el.jsonObject
            QaIssue(
                severity    = o["severity"]?.jsonPrimitive?.content ?: "minor",
                category    = o["category"]?.jsonPrimitive?.content ?: "",
                description = o["description"]?.jsonPrimitive?.content ?: "",
                file        = o["file"]?.jsonPrimitive?.contentOrNull,
                fix         = o["fix"]?.jsonPrimitive?.content ?: "",
                source      = o["source"]?.jsonPrimitive?.content ?: "llm",
            )
        } ?: emptyList()

        val passedChecks = root["passed_checks"]?.jsonArray
            ?.map { it.jsonPrimitive.content } ?: emptyList()

        return QaReport(
            passed         = root["pass"]?.jsonPrimitive?.boolean ?: false,
            compositeScore = root["score"]?.jsonPrimitive?.int ?: 0,
            summary        = root["summary"]?.jsonPrimitive?.content ?: "",
            scoresDetail   = scoresDetail,
            issues         = issues,
            passedChecks   = passedChecks,
        )
    }
}

// ── Data classes ─────────────────────────────────────────────

data class QaReport(
    val passed: Boolean,
    val compositeScore: Int,
    val summary: String,
    val scoresDetail: Map<String, Int>,
    val issues: List<QaIssue>,
    val passedChecks: List<String>,
)

data class QaIssue(
    val severity: String,
    val category: String,
    val description: String,
    val file: String?,
    val fix: String,
    val source: String,
)
