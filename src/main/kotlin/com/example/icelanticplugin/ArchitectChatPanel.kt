package com.example.icelanticplugin

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import java.awt.*
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import javax.swing.*
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.StyleConstants

/**
 * Onglet "Architecte" du Tool Window.
 *
 * Interface de chat conversationnel avec l'agent Architecte.
 * L'Architecte pose des questions pour clarifier les besoins,
 * puis synthétise la conversation en description structurée
 * prête à être passée au pipeline.
 *
 * Quand l'utilisateur clique "Valider et générer", le résumé
 * est envoyé à l'onglet Generator qui lance le pipeline.
 */
class ArchitectChatPanel(
    private val project: Project,
    private val onReadyToGenerate: (description: String) -> Unit,
) {
    val component: JComponent = buildUI()

    private lateinit var chatPane: JTextPane
    private lateinit var inputField: JTextField
    private lateinit var sendButton: JButton
    private lateinit var validateButton: JButton
    private lateinit var resetButton: JButton
    private lateinit var summaryArea: JTextArea
    private lateinit var summaryPanel: JPanel

    private val conversationHistory = mutableListOf<Map<String, String>>()
    private var currentSummary: String? = null
    private var architectRunner: ArchitectChatRunner? = null

    private fun buildUI(): JPanel {
        val root = JPanel(BorderLayout(0, 8))
        root.border = JBUI.Borders.empty(8)

        // En-tête
        val header = JLabel("Décris ton app à l'Architecte — il te posera des questions pour clarifier tes besoins.")
        header.foreground = JBColor.GRAY
        header.font = header.font.deriveFont(12f)
        root.add(header, BorderLayout.NORTH)

        // Zone de chat
        chatPane = JTextPane()
        chatPane.isEditable = false
        val chatScroll = JBScrollPane(chatPane)
        chatScroll.preferredSize = Dimension(0, 400)

        // Zone résumé (cachée jusqu'à la validation)
        summaryArea = JTextArea(6, 40)
        summaryArea.lineWrap = true
        summaryArea.wrapStyleWord = true
        summaryArea.border = JBUI.Borders.empty(6)
        summaryArea.font = summaryArea.font.deriveFont(12f)

        summaryPanel = JPanel(BorderLayout(0, 4))
        summaryPanel.border = BorderFactory.createTitledBorder("Résumé généré — tu peux l'éditer avant de lancer")
        summaryPanel.add(JBScrollPane(summaryArea), BorderLayout.CENTER)

        validateButton = JButton("Valider et lancer le pipeline")
        validateButton.background = JBColor(0x2E7D32, 0x388E3C)
        validateButton.foreground = JBColor.WHITE
        validateButton.addActionListener { onValidate() }
        summaryPanel.add(validateButton, BorderLayout.SOUTH)
        summaryPanel.isVisible = false

        val centerPanel = JPanel(BorderLayout(0, 6))
        centerPanel.add(chatScroll, BorderLayout.CENTER)
        centerPanel.add(summaryPanel, BorderLayout.SOUTH)
        root.add(centerPanel, BorderLayout.CENTER)

        // Barre d'entrée
        root.add(buildInputBar(), BorderLayout.SOUTH)

        // Message d'accueil de l'Architecte
        appendMessage(
            role = "architecte",
            text = "Bonjour ! Je suis l'Architecte. Décris-moi l'app que tu veux développer — " +
                   "en quelques mots ou autant de détails que tu veux. " +
                   "Je te poserai des questions pour préciser les besoins avant de produire les specs."
        )

        return root
    }

    private fun buildInputBar(): JPanel {
        val panel = JPanel(BorderLayout(6, 0))
        panel.border = JBUI.Borders.emptyTop(4)

        inputField = JTextField()
        inputField.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER && !e.isShiftDown) {
                    e.consume()
                    onSend()
                }
            }
        })
        panel.add(inputField, BorderLayout.CENTER)

        val buttons = JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0))

        sendButton = JButton("Envoyer")
        sendButton.addActionListener { onSend() }
        buttons.add(sendButton)

        val summarizeButton = JButton("Résumer et valider")
        summarizeButton.toolTipText = "Demande à l'Architecte de synthétiser la conversation"
        summarizeButton.addActionListener { onRequestSummary() }
        buttons.add(summarizeButton)

        resetButton = JButton("Recommencer")
        resetButton.addActionListener { onReset() }
        buttons.add(resetButton)

        panel.add(buttons, BorderLayout.EAST)
        return panel
    }

    // ── Actions ──────────────────────────────────────────────

    private fun onSend() {
        val text = inputField.text.trim()
        if (text.isEmpty()) return
        inputField.text = ""

        appendMessage("toi", text)
        conversationHistory.add(mapOf("role" to "user", "content" to text))

        setInputEnabled(false)
        architectRunner = ArchitectChatRunner(
            project = project,
            history = conversationHistory.toList(),
            mode = ArchitectMode.CHAT,
            onToken = { token -> appendToken(token) },
            onComplete = { fullResponse ->
                conversationHistory.add(mapOf("role" to "assistant", "content" to fullResponse))
                finalizeAssistantMessage()
                setInputEnabled(true)

                // Détecte si l'Architecte propose de valider
                if (fullResponse.contains("valider", ignoreCase = true) ||
                    fullResponse.contains("suffisamment", ignoreCase = true) ||
                    fullResponse.contains("assez d'informations", ignoreCase = true)) {
                    showValidationHint()
                }
            },
            onError = { err ->
                appendMessage("système", "Erreur : $err")
                setInputEnabled(true)
            }
        )
        architectRunner!!.start()
        startAssistantMessage()
    }

    private fun onRequestSummary() {
        if (conversationHistory.isEmpty()) {
            appendMessage("système", "Commence d'abord par décrire ton app.")
            return
        }
        setInputEnabled(false)
        appendMessage("système", "Génération du résumé...")

        architectRunner = ArchitectChatRunner(
            project = project,
            history = conversationHistory.toList(),
            mode = ArchitectMode.SUMMARIZE,
            onToken = { _ -> },
            onComplete = { summary ->
                currentSummary = summary
                ApplicationManager.getApplication().invokeLater {
                    summaryArea.text = summary
                    summaryPanel.isVisible = true
                    appendMessage("architecte", "J'ai synthétisé nos échanges ci-dessous. " +
                        "Tu peux modifier le résumé si besoin, puis cliquer sur \"Valider et lancer le pipeline\".")
                    setInputEnabled(true)
                }
            },
            onError = { err ->
                appendMessage("système", "Erreur lors du résumé : $err")
                setInputEnabled(true)
            }
        )
        architectRunner!!.start()
    }

    private fun onValidate() {
        val description = summaryArea.text.trim()
        if (description.isEmpty()) {
            appendMessage("système", "Le résumé est vide — génère-le d'abord.")
            return
        }
        currentSummary = description
        appendMessage("système", "Requirements validés — passage au pipeline...")
        onReadyToGenerate(description)
    }

    private fun onReset() {
        conversationHistory.clear()
        currentSummary = null
        chatPane.text = ""
        summaryArea.text = ""
        summaryPanel.isVisible = false
        architectRunner?.cancel()

        appendMessage(
            "architecte",
            "Conversation réinitialisée. Décris-moi ta nouvelle app !"
        )
    }

    // ── UI helpers ───────────────────────────────────────────

    private var assistantBuffer = StringBuilder()
    private var assistantMsgStart = 0

    private fun startAssistantMessage() {
        assistantBuffer.clear()
        ApplicationManager.getApplication().invokeLater {
            val doc = chatPane.styledDocument
            assistantMsgStart = doc.length
            val attrs = roleAttrs("architecte")
            doc.insertString(doc.length, "\nArchitecte : ", attrs)
        }
    }

    private fun appendToken(token: String) {
        assistantBuffer.append(token)
        ApplicationManager.getApplication().invokeLater {
            val doc = chatPane.styledDocument
            val attrs = SimpleAttributeSet()
            StyleConstants.setForeground(attrs, chatPane.foreground)
            doc.insertString(doc.length, token, attrs)
            chatPane.caretPosition = doc.length
        }
    }

    private fun finalizeAssistantMessage() {
        ApplicationManager.getApplication().invokeLater {
            val doc = chatPane.styledDocument
            doc.insertString(doc.length, "\n", SimpleAttributeSet())
        }
    }

    private fun appendMessage(role: String, text: String) {
        ApplicationManager.getApplication().invokeLater {
            val doc = chatPane.styledDocument
            val label = when (role) {
                "toi"       -> "\nToi : "
                "architecte"-> "\nArchitecte : "
                else        -> "\n— "
            }
            val labelAttrs = roleAttrs(role)
            doc.insertString(doc.length, label, labelAttrs)

            val bodyAttrs = SimpleAttributeSet()
            StyleConstants.setForeground(bodyAttrs, chatPane.foreground)
            doc.insertString(doc.length, "$text\n", bodyAttrs)
            chatPane.caretPosition = doc.length
        }
    }

    private fun roleAttrs(role: String): SimpleAttributeSet {
        val attrs = SimpleAttributeSet()
        StyleConstants.setBold(attrs, true)
        StyleConstants.setForeground(attrs, when (role) {
            "toi"        -> JBColor(0x1565C0, 0x64B5F6)
            "architecte" -> JBColor(0x6A1B9A, 0xCE93D8)
            else         -> JBColor.GRAY
        })
        return attrs
    }

    private fun showValidationHint() {
        ApplicationManager.getApplication().invokeLater {
            appendMessage("système",
                "→ Clique sur \"Résumer et valider\" quand tu es prêt à lancer la génération."
            )
        }
    }

    private fun setInputEnabled(enabled: Boolean) {
        ApplicationManager.getApplication().invokeLater {
            inputField.isEnabled = enabled
            sendButton.isEnabled = enabled
            if (enabled) inputField.requestFocusInWindow()
        }
    }
}
