package com.example.icelanticplugin

import com.intellij.openapi.project.Project
import kotlinx.serialization.json.*
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

enum class ArchitectMode { CHAT, SUMMARIZE }

private const val SYSTEM_CHAT = """Tu es un architecte logiciel qui aide à définir une application mobile.
Tu dois couvrir OBLIGATOIREMENT les deux dimensions suivantes avant de proposer de valider :

FONCTIONNEL (à couvrir en priorité) :
- Quel problème l'app résout-elle pour l'utilisateur ?
- Quelles sont les fonctionnalités principales, une par une ?
- Comment l'utilisateur interagit-il avec l'app au quotidien ?
- Quels sont les parcours utilisateur principaux ?
- Y a-t-il des niveaux, profils ou rôles utilisateur ?
- Quels contenus ou données l'utilisateur crée, consulte, modifie ?

TECHNIQUE (à couvrir ensuite) :
- Persistance des données (locale, cloud ?)
- Intégrations API externes ?
- Contraintes de performance ou sécurité ?

Règles de conversation :
- Pose UNE seule question à la fois
- Commence TOUJOURS par le fonctionnel avant le technique
- Si l'utilisateur est vague, demande un exemple concret
- Ne propose de valider QUE quand les deux dimensions sont couvertes
- Reste concis : 2-3 phrases maximum par réponse"""

private const val SYSTEM_SUMMARIZE = """Tu es un architecte logiciel. Tu reçois l'historique 
d'une conversation avec un utilisateur sur son app Android.

Synthétise cette conversation en une description structurée, complète et technique, 
prête à être utilisée pour générer des specs Android.

La description doit couvrir :
- Objectif de l'app et utilisateur cible
- Fonctionnalités détaillées avec comportement attendu
- Écrans et flux de navigation
- Données à persister et intégrations API
- Contraintes techniques mentionnées
- Niveaux / profils utilisateur si pertinent

Écris en prose structurée, en français, sans titre Markdown. 
Sois précis et technique — c'est ce texte qui alimentera la génération de code."""

/**
 * Lance un appel streaming à l'API Anthropic pour le chat avec l'Architecte.
 * Utilise l'API HTTP directement (pas de dépendance SDK) pour le streaming token par token.
 */
class ArchitectChatRunner(
    private val project: Project,
    private val history: List<Map<String, String>>,
    private val mode: ArchitectMode,
    private val onToken: (String) -> Unit,
    private val onComplete: (String) -> Unit,
    private val onError: (String) -> Unit,
) {
    private var thread: Thread? = null

    fun start() {
        thread = Thread(::run, "ArchitectChat")
        thread!!.isDaemon = true
        thread!!.start()
    }

    fun cancel() { thread?.interrupt() }

    private fun run() {
        val apiKey = System.getenv("ANTHROPIC_API_KEY") ?: run {
            onError("ANTHROPIC_API_KEY non définie dans l'environnement.")
            return
        }

        val systemPrompt = if (mode == ArchitectMode.CHAT) SYSTEM_CHAT else SYSTEM_SUMMARIZE

        // Pour le résumé, on ajoute un message user synthétique
        val messages = if (mode == ArchitectMode.SUMMARIZE) {
            history + listOf(mapOf(
                "role" to "user",
                "content" to "Synthétise notre conversation en description structurée pour le pipeline."
            ))
        } else {
            history
        }

        val body = buildJsonBody(systemPrompt, messages)

        try {
            val url = URL("https://api.anthropic.com/v1/messages")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-api-key", apiKey)
            conn.setRequestProperty("anthropic-version", "2023-06-01")
            conn.doOutput = true

            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            
            if (conn.responseCode != 200) {
    		val errorBody = conn.errorStream?.bufferedReader()?.readText() ?: "no error body"
    		onError("HTTP ${conn.responseCode} — $errorBody")
    		return
	    }

            val fullResponse = StringBuilder()
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    if (Thread.currentThread().isInterrupted) return

                    val l = line!!
                    if (!l.startsWith("data: ")) continue
                    val data = l.removePrefix("data: ").trim()
                    if (data == "[DONE]") break

                    try {
                        val json = Json.parseToJsonElement(data).jsonObject
                        val type = json["type"]?.jsonPrimitive?.content
                        if (type == "content_block_delta") {
                            val delta = json["delta"]?.jsonObject
                            val token = delta?.get("text")?.jsonPrimitive?.content ?: continue
                            fullResponse.append(token)
                            onToken(token)
                        }
                    } catch (_: Exception) { /* ignore malformed SSE lines */ }
                }
            }

            onComplete(fullResponse.toString())

        } catch (e: InterruptedException) {
            // Annulé proprement
        } catch (e: Exception) {
            onError(e.message ?: "Erreur inconnue")
        }
    }

    private fun buildJsonBody(system: String, messages: List<Map<String, String>>): String {
        val msgs = buildJsonArray {
            messages.forEach { msg ->
                addJsonObject {
                    put("role", msg["role"] ?: "user")
                    put("content", msg["content"] ?: "")
                }
            }
        }
        return buildJsonObject {
            put("model", "claude-sonnet-4-5")
            put("max_tokens", 1024)
            put("stream", true)
            put("system", system)
            put("messages", msgs)
        }.toString()
    }
}
