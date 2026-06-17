package com.example.icelanticplugin

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.*
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.StyleConstants

/**
 * Panel principal du plugin — affiché dans le Tool Window.
 *
 * Contient :
 *   - Champ de description de l'app
 *   - Bouton "Générer" qui lance le pipeline Python
 *   - Zone de logs en streaming (stdout du subprocess)
 *   - Zone de rapport QA (score composite, issues)
 *   - Bouton "Écrire les fichiers" qui injecte le code dans le projet
 */
class IcelandicTutorPanel(private val project: Project) {

    val component: JComponent = buildUI()

    private lateinit var descriptionArea: JBTextArea
    private lateinit var logPane: JTextPane
    private lateinit var qaPane: JTextPane
    private lateinit var generateButton: JButton
    private lateinit var writeFilesButton: JButton
    private lateinit var iterationsCombo: ComboBox<Int>
    private lateinit var resumeCheckbox: JCheckBox

    private var lastGeneratedCode: String? = null
    private var pipelineRunner: PipelineRunner? = null

    private fun buildUI(): JPanel {
        val root = JPanel(BorderLayout(0, 8))
        root.border = JBUI.Borders.empty(8)

        // ── En-tête ──────────────────────────────────────────────
        root.add(buildHeader(), BorderLayout.NORTH)

        // ── Centre : logs + rapport QA côte à côte ───────────────
        val center = JSplitPane(JSplitPane.VERTICAL_SPLIT)
        center.topComponent = buildLogsPanel()
        center.bottomComponent = buildQaPanel()
        center.resizeWeight = 0.6
        root.add(center, BorderLayout.CENTER)

        // ── Pied : boutons d'action ───────────────────────────────
        root.add(buildFooter(), BorderLayout.SOUTH)

        return root
    }

    private fun buildHeader(): JPanel {
        val panel = JPanel(BorderLayout(0, 6))

        val title = JLabel("Icelandic Tutor — Pipeline IA")
        title.font = title.font.deriveFont(14f)
        panel.add(title, BorderLayout.NORTH)

        descriptionArea = JBTextArea(DEFAULT_DESCRIPTION, 5, 40)
        descriptionArea.lineWrap = true
        descriptionArea.wrapStyleWord = true
        val scrollDesc = JBScrollPane(descriptionArea)
        scrollDesc.preferredSize = Dimension(0, 100)
        panel.add(JLabel("Description de l'app :"), BorderLayout.CENTER)

        val descPanel = JPanel(BorderLayout())
        descPanel.add(JLabel("Description de l'app :"), BorderLayout.NORTH)
        descPanel.add(scrollDesc, BorderLayout.CENTER)

        val optionsPanel = JPanel(FlowLayout(FlowLayout.LEFT, 8, 0))
        optionsPanel.add(JLabel("Itérations max :"))
        iterationsCombo = ComboBox(arrayOf(1, 2, 3, 4, 5))
        iterationsCombo.selectedItem = 3
        optionsPanel.add(iterationsCombo)
        resumeCheckbox = JCheckBox("Reprendre session existante", false)
        optionsPanel.add(resumeCheckbox)
        descPanel.add(optionsPanel, BorderLayout.SOUTH)

        return descPanel
    }

    private fun buildLogsPanel(): JPanel {
        val panel = JPanel(BorderLayout())
        panel.add(JLabel("Logs du pipeline :"), BorderLayout.NORTH)
        logPane = JTextPane()
        logPane.isEditable = false
        logPane.background = JBColor(0xF5F5F5, 0x1E1E1E)
        logPane.font = logPane.font.deriveFont(11f)
        panel.add(JBScrollPane(logPane), BorderLayout.CENTER)
        return panel
    }

    private fun buildQaPanel(): JPanel {
        val panel = JPanel(BorderLayout())
        panel.add(JLabel("Rapport QA :"), BorderLayout.NORTH)
        qaPane = JTextPane()
        qaPane.isEditable = false
        panel.add(JBScrollPane(qaPane), BorderLayout.CENTER)
        return panel
    }

    private fun buildFooter(): JPanel {
        val panel = JPanel(FlowLayout(FlowLayout.LEFT, 8, 0))

        generateButton = JButton("Générer l'app")
        generateButton.addActionListener { onGenerate() }
        panel.add(generateButton)

        writeFilesButton = JButton("Écrire les fichiers dans le projet")
        writeFilesButton.isEnabled = false
        writeFilesButton.addActionListener { onWriteFiles() }
        panel.add(writeFilesButton)

        val clearButton = JButton("Effacer les logs")
        clearButton.addActionListener {
            logPane.text = ""
            qaPane.text = ""
        }
        panel.add(clearButton)

        return panel
    }

    // ── API publique pour l'onglet Architecte ────────────────────

    fun setDescriptionFromArchitect(description: String) {
        ApplicationManager.getApplication().invokeLater {
            descriptionArea.text = description
            appendLog("✅ Description reçue depuis l'Architecte.", LogLevel.SUCCESS)
        }
    }

    fun startGeneration() {
        ApplicationManager.getApplication().invokeLater { onGenerate() }
    }

    // ── Actions ──────────────────────────────────────────────────

    private fun onGenerate() {
        generateButton.isEnabled = false
        writeFilesButton.isEnabled = false
        lastGeneratedCode = null
        logPane.text = ""
        qaPane.text = ""

        val description = descriptionArea.text.trim()
        val maxIter = iterationsCombo.selectedItem as Int
        val resume = resumeCheckbox.isSelected

        pipelineRunner = PipelineRunner(
            project = project,
            description = description,
            maxIterations = maxIter,
            resume = resume,
            onLog = { line -> appendLog(line, LogLevel.INFO) },
            onError = { line -> appendLog(line, LogLevel.ERROR) },
            onQaReport = { report -> showQaReport(report) },
            onCodeReady = { code ->
                lastGeneratedCode = code
                ApplicationManager.getApplication().invokeLater {
                    writeFilesButton.isEnabled = true
                    generateButton.isEnabled = true
                }
            },
            onComplete = {
                ApplicationManager.getApplication().invokeLater {
                    generateButton.isEnabled = true
                }
            }
        )
        pipelineRunner!!.start()
    }

    private fun onWriteFiles() {
        val code = lastGeneratedCode ?: return
        val writer = FileWriter(project)
        val result = writer.writeFiles(code)

        appendLog("", LogLevel.INFO)
        appendLog("── Fichiers écrits dans le projet ──────────────", LogLevel.INFO)
        result.written.forEach { appendLog("  ✓ $it", LogLevel.SUCCESS) }
        result.errors.forEach { appendLog("  ✗ $it", LogLevel.ERROR) }

        if (result.written.isNotEmpty()) {
            // Ouvre le premier fichier dans l'éditeur
            writer.openInEditor(result.written.first())
            // Lance la compilation
            BuildRunner(project).runBuild { buildOutput ->
                appendLog("", LogLevel.INFO)
                appendLog("── Résultat compilation ────────────────────────", LogLevel.INFO)
                buildOutput.forEach { line ->
                    val level = if ("error" in line.lowercase()) LogLevel.ERROR else LogLevel.INFO
                    appendLog(line, level)
                }
            }
            notify("${result.written.size} fichiers écrits. Compilation lancée.")
        }
    }

    // ── UI helpers ───────────────────────────────────────────────

    private enum class LogLevel { INFO, ERROR, SUCCESS }

    private fun appendLog(text: String, level: LogLevel) {
        ApplicationManager.getApplication().invokeLater {
            val doc = logPane.styledDocument
            val attrs = SimpleAttributeSet()
            StyleConstants.setForeground(attrs, when (level) {
                LogLevel.ERROR   -> JBColor.RED
                LogLevel.SUCCESS -> JBColor(0x008000, 0x78D87C)
                LogLevel.INFO    -> logPane.foreground
            })
            doc.insertString(doc.length, "$text\n", attrs)
            logPane.caretPosition = doc.length
        }
    }

    private fun showQaReport(report: QaReport) {
        ApplicationManager.getApplication().invokeLater {
            val doc = qaPane.styledDocument
            doc.remove(0, doc.length)

            fun append(text: String, color: java.awt.Color? = null) {
                val attrs = SimpleAttributeSet()
                if (color != null) StyleConstants.setForeground(attrs, color)
                doc.insertString(doc.length, "$text\n", attrs)
            }

            val statusColor = if (report.passed) JBColor(0x008000, 0x78D87C) else JBColor.RED
            val status = if (report.passed) "✅ PASS" else "❌ FAIL"
            append("$status — Score : ${report.compositeScore}/100", statusColor)

            val scores = report.scoresDetail
            append("  Structure : ${scores["structure"]}  Tests : ${scores["tests"]}  LLM : ${scores["llm"]}")
            append("  ${report.summary}")
            append("")

            report.issues.forEach { issue ->
                val emoji = when (issue.severity) { "critical" -> "🔴"; "major" -> "🟠"; else -> "🟡" }
                val issueColor = when (issue.severity) {
                    "critical" -> JBColor.RED
                    "major"    -> JBColor(0xFF8C00, 0xFFA500)
                    else       -> JBColor(0xB8860B, 0xFFD700)
                }
                append("$emoji [${issue.source}] ${issue.description}", issueColor)
                issue.file?.let { append("   Fichier : $it") }
                append("   Fix : ${issue.fix}")
                append("")
            }

            if (report.passedChecks.isNotEmpty()) {
                append("Points validés :", JBColor(0x008000, 0x78D87C))
                report.passedChecks.take(5).forEach { append("  ✓ $it") }
            }
        }
    }

    private fun notify(message: String) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup("IcelandicTutor.Notifications")
            .createNotification(message, NotificationType.INFORMATION)
            .notify(project)
    }

    companion object {
        private val DEFAULT_DESCRIPTION = """App Android pour apprendre l'islandais par conversation avec un tuteur IA.
Le tuteur s'adapte au niveau (débutant/intermédiaire/avancé), corrige les erreurs 
et challenge l'utilisateur. Interface en français, contenu en islandais."""
    }
}
