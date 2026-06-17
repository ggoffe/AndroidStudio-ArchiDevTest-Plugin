package com.example.icelanticplugin

import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory

/**
 * Crée le Tool Window "Icelandic Tutor" avec deux onglets :
 *   1. "Architecte"  — chat conversationnel pour définir les besoins
 *   2. "Generator"   — pipeline Dev↔QA piloté par requirements
 *
 * Quand l'utilisateur valide dans l'onglet Architecte, la description
 * synthétisée est injectée dans le Generator et l'onglet bascule automatiquement.
 */
class IcelandicTutorToolWindowFactory : ToolWindowFactory {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val contentFactory = ContentFactory.getInstance()

        // Onglet Generator créé en premier (référence nécessaire pour le callback)
        val generatorPanel = IcelandicTutorPanel(project)
        val generatorContent = contentFactory.createContent(
            generatorPanel.component, "Generator", false
        )

        // Onglet Architecte — callback vers Generator quand la description est prête
        val architectPanel = ArchitectChatPanel(
            project = project,
            onReadyToGenerate = { description ->
                // Injecte la description dans le Generator
                generatorPanel.setDescriptionFromArchitect(description)
                // Bascule vers l'onglet Generator
                toolWindow.contentManager.setSelectedContent(generatorContent)
                // Lance le pipeline automatiquement
                generatorPanel.startGeneration()
            }
        )
        val architectContent = contentFactory.createContent(
            architectPanel.component, "Architecte", false
        )

        // L'onglet Architecte est affiché en premier
        toolWindow.contentManager.addContent(architectContent)
        toolWindow.contentManager.addContent(generatorContent)
    }
}
