package com.example.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.api.*
import com.example.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URLEncoder

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getDatabase(application)
    private val repository = ChatRepository(database.chatDao())

    // All available chat sessions
    val sessions: StateFlow<List<ChatSession>> = repository.allSessions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Current active chat session ID
    val activeSessionId = MutableStateFlow<Int?>(null)

    // Current active session
    val activeSession: StateFlow<ChatSession?> = activeSessionId
        .flatMapLatest { id ->
            if (id == null) flowOf<ChatSession?>(null)
            else flow {
                emit(repository.getSessionById(id))
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // Messages for the active chat session
    val activeMessages: StateFlow<List<ChatMessage>> = activeSessionId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList())
            else repository.getMessagesForSession(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Input message state
    val inputText = MutableStateFlow("")

    // Settings & State flags
    val isGenerating = MutableStateFlow(false)
    val isHighIntelligence = MutableStateFlow(false) // Toggles between gemini-3.5-flash & gemini-3.1-pro-preview
    val isImageGenerationMode = MutableStateFlow(false) // Toggles image generation

    // Attached file state
    val attachedFileUri = MutableStateFlow<Uri?>(null)
    val attachedFileName = MutableStateFlow<String?>(null)
    val attachedFileMimeType = MutableStateFlow<String?>(null)
    private var attachedFileBase64: String? = null

    // Error messages and API key fallbacks
    val errorMessage = MutableStateFlow<String?>(null)
    
    private val sharedPrefs = application.getSharedPreferences("omnimind_prefs", Context.MODE_PRIVATE)
    val userApiKey = MutableStateFlow(sharedPrefs.getString("user_api_key", "") ?: "")

    init {
        // Automatically open the latest session if available
        viewModelScope.launch {
            sessions.collect { list ->
                if (activeSessionId.value == null && list.isNotEmpty()) {
                    activeSessionId.value = list.first().id
                }
            }
        }
    }

    // Save custom user API key if requested
    fun saveUserApiKey(key: String) {
        userApiKey.value = key
        sharedPrefs.edit().putString("user_api_key", key).apply()
        errorMessage.value = null
    }

    // Get the effective API Key to use (User input -> BuildConfig fallback)
    private fun getEffectiveApiKey(): String {
        val customKey = userApiKey.value.trim()
        if (customKey.isNotEmpty()) return customKey
        
        // ReturnBuildConfig key (handling some templates returning "MY_GEMINI_API_KEY" or empty as placeholder)
        val configKey = BuildConfig.GEMINI_API_KEY
        if (configKey.isNotEmpty() && configKey != "MY_GEMINI_API_KEY") {
            return configKey
        }
        return ""
    }

    // Toggle high intelligence model (Pro model)
    fun toggleHighIntelligence() {
        isHighIntelligence.value = !isHighIntelligence.value
    }

    // Toggle image generator mode
    fun toggleImageGenerationMode() {
        isImageGenerationMode.value = !isImageGenerationMode.value
    }

    // Create a new chat session
    fun startNewChat(defaultTitle: String = "New Chat") {
        viewModelScope.launch {
            val newId = repository.createSession(defaultTitle)
            activeSessionId.value = newId.toInt()
            clearAttachment()
            inputText.value = ""
            isImageGenerationMode.value = false
        }
    }

    // Rename active chat
    fun renameActiveChat(newTitle: String) {
        val sessionId = activeSessionId.value ?: return
        if (newTitle.trim().isEmpty()) return
        viewModelScope.launch {
            repository.updateSessionTitle(sessionId, newTitle)
        }
    }

    // Delete a chat session
    fun deleteChat(sessionId: Int) {
        viewModelScope.launch {
            repository.deleteSession(sessionId)
            if (activeSessionId.value == sessionId) {
                // Find another session or reset
                val remaining = sessions.value.filter { it.id != sessionId }
                if (remaining.isNotEmpty()) {
                    activeSessionId.value = remaining.first().id
                } else {
                    activeSessionId.value = null
                }
            }
        }
    }

    // Handle File Attachment Selection
    fun attachFile(uri: Uri) {
        val context = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val contentResolver = context.contentResolver
                val mimeType = contentResolver.getType(uri) ?: "application/octet-stream"
                var name = "Attached File"

                contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex != -1 && cursor.moveToFirst()) {
                        name = cursor.getString(nameIndex)
                    }
                }

                val inputStream: InputStream? = contentResolver.openInputStream(uri)
                val bytes = inputStream?.readBytes()
                inputStream?.close()

                if (bytes != null) {
                    attachedFileUri.value = uri
                    attachedFileName.value = name
                    attachedFileMimeType.value = mimeType
                    attachedFileBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                } else {
                    errorMessage.value = "Failed to read attached file."
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Error attaching file", e)
                errorMessage.value = "Error attaching file: ${e.message}"
            }
        }
    }

    // Clear file attachment
    fun clearAttachment() {
        attachedFileUri.value = null
        attachedFileName.value = null
        attachedFileMimeType.value = null
        attachedFileBase64 = null
    }

    // Clear active error
    fun clearError() {
        errorMessage.value = null
    }

    // Main Send Message action
    fun sendMessage() {
        val text = inputText.value.trim()
        val hasAttachment = attachedFileUri.value != null
        
        if (text.isEmpty() && !hasAttachment) return

        viewModelScope.launch {
            var currentSessionId = activeSessionId.value
            if (currentSessionId == null) {
                // Create a session on-the-fly if none exists
                val initialTitle = if (text.length > 20) text.take(20) + "..." else if (text.isNotEmpty()) text else "File Attachment"
                currentSessionId = repository.createSession(initialTitle).toInt()
                activeSessionId.value = currentSessionId
            }

            // Save user message to Room
            val userMsg = ChatMessage(
                sessionId = currentSessionId,
                role = "user",
                text = text,
                localFileUri = attachedFileUri.value?.toString(),
                localFileName = attachedFileName.value,
                localFileMimeType = attachedFileMimeType.value
            )
            repository.insertMessage(userMsg)

            // Auto-rename the chat from "New Chat" if this is the first real message
            val currentSession = activeSession.value
            if (currentSession != null && currentSession.title == "New Chat" && text.isNotEmpty()) {
                val newTitle = if (text.length > 25) text.take(25) + "..." else text
                repository.updateSessionTitle(currentSessionId, newTitle)
            }

            // Clear input and current attachment triggers
            val sendText = text
            val sendBase64 = attachedFileBase64
            val sendMime = attachedFileMimeType.value
            val isImageMode = isImageGenerationMode.value

            inputText.value = ""
            clearAttachment()

            // Call AI model
            isGenerating.value = true
            errorMessage.value = null

            try {
                if (isImageMode) {
                    generateImageFlow(currentSessionId, sendText)
                } else {
                    generateTextFlow(currentSessionId, sendText, sendBase64, sendMime)
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "API execution failed", e)
                errorMessage.value = "API Error: ${e.localizedMessage ?: "Unknown error"}"
                
                // Save failure message from AI
                repository.insertMessage(
                    ChatMessage(
                        sessionId = currentSessionId,
                        role = "model",
                        text = "I encountered an error processing that request. Please verify that your internet connection is active and your Gemini API Key is entered correctly."
                    )
                )
            } finally {
                isGenerating.value = false
            }
        }
    }

    // Text conversation routine (supports attachments and conversational context)
    private suspend fun generateTextFlow(
        sessionId: Int,
        userPrompt: String,
        fileBase64: String?,
        fileMime: String?
    ) {
        val apiKey = getEffectiveApiKey()
        if (apiKey.isEmpty()) {
            errorMessage.value = "Gemini API Key is missing. Please enter your API Key in the Sidebar settings to unlock fully functional chats!"
            repository.insertMessage(
                ChatMessage(
                    sessionId = sessionId,
                    role = "model",
                    text = "⚠️ **Gemini API Key Missing**\n\nPlease enter your API Key in the Sidebar Settings menu on the left to activate me! You can get a free key from Google AI Studio."
                )
            )
            return
        }

        // 1. Gather historical context for multi-turn conversational memory
        val history = repository.getMessagesForSession(sessionId).first().takeLast(16) // Limit to last 16 turns to fit window gracefully

        val contents = mutableListOf<GeminiContent>()
        
        // Format history for Gemini API
        for (msg in history) {
            val parts = mutableListOf<GeminiPart>()
            if (msg.text.isNotEmpty()) {
                parts.add(GeminiPart(text = msg.text))
            }
            // (Note: To keep prompt payload light, we don't re-upload previous Base64 attachments in history, but we could if needed)
            contents.add(GeminiContent(role = msg.role, parts = parts))
        }

        // Add the current message (with attachment if present)
        val currentParts = mutableListOf<GeminiPart>()
        if (userPrompt.isNotEmpty()) {
            currentParts.add(GeminiPart(text = userPrompt))
        }
        if (fileBase64 != null && fileMime != null) {
            currentParts.add(GeminiPart(inlineData = GeminiInlineData(mimeType = fileMime, data = fileBase64)))
        }

        // Replace or confirm the last turn contains current active parts
        if (contents.isNotEmpty() && contents.last().role == "user") {
            // Re-align last content to have full attachment data
            contents[contents.lastIndex] = GeminiContent(role = "user", parts = currentParts)
        } else {
            contents.add(GeminiContent(role = "user", parts = currentParts))
        }

        // Choose model based on setting
        val model = if (isHighIntelligence.value) "gemini-3.1-pro-preview" else "gemini-3.5-flash"

        val systemInstruction = GeminiContent(
            parts = listOf(
                GeminiPart(
                    text = "You are OmniMind AI, an exceptionally helpful, advanced Android AI Assistant. " +
                           "You can help with computer science, software engineering, writing clean code (always formatted nicely in markdown blocks), doing school homework (step-by-step explanations for math, science, history), and answering any general questions. " +
                           "Keep responses structured, engaging, and clear."
                )
            )
        )

        val request = GenerateContentRequest(
            contents = contents,
            systemInstruction = systemInstruction,
            generationConfig = GeminiGenerationConfig(temperature = 0.7f)
        )

        val response = withContext(Dispatchers.IO) {
            GeminiClient.service.generateContent(model, apiKey, request)
        }

        val responseText = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text
            ?: "I received an empty response. Please try sending your message again."

        // Save AI reply to Room
        repository.insertMessage(
            ChatMessage(
                sessionId = sessionId,
                role = "model",
                text = responseText
            )
        )

        // Extract memory bullet points in background to keep context fresh
        triggerMemoryExtraction(sessionId)
    }

    // Image generation flow utilizing Pollinations AI and Gemini prompt enhancement
    private suspend fun generateImageFlow(sessionId: Int, rawPrompt: String) {
        val apiKey = getEffectiveApiKey()
        
        var enhancedPrompt = rawPrompt
        
        // 1. If we have a Gemini API key, let's ask Gemini to enhance the prompt for spectacular results!
        if (apiKey.isNotEmpty() && rawPrompt.isNotEmpty()) {
            try {
                val enhancementRequest = GenerateContentRequest(
                    contents = listOf(
                        GeminiContent(
                            role = "user",
                            parts = listOf(
                                GeminiPart(
                                    text = "Enhance the following text to create a descriptive, high-fidelity image prompt for a text-to-image generator. " +
                                           "Focus on aesthetic details, lighting, camera quality, style, and cinematic features. Keep your response brief, " +
                                           "consisting of ONLY the enhanced prompt. Do not write introductory words or conversational greetings. " +
                                           "Original Prompt: \"$rawPrompt\""
                                )
                            )
                        )
                    ),
                    generationConfig = GeminiGenerationConfig(temperature = 0.8f, maxOutputTokens = 150)
                )

                val response = withContext(Dispatchers.IO) {
                    GeminiClient.service.generateContent("gemini-3.5-flash", apiKey, enhancementRequest)
                }
                
                val textResponse = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text?.trim()
                if (!textResponse.isNullOrEmpty() && !textResponse.contains("Error", ignoreCase = true)) {
                    enhancedPrompt = textResponse
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Prompt enhancement failed, fallback to raw", e)
            }
        }

        // Encode prompt for URL
        val encodedPrompt = withContext(Dispatchers.IO) {
            URLEncoder.encode(enhancedPrompt, "UTF-8")
        }

        // Pollinations AI produces fully free, immediate image generation
        val seed = System.currentTimeMillis()
        val generatedUrl = "https://image.pollinations.ai/prompt/$encodedPrompt?width=1024&height=1024&nologo=true&seed=$seed"

        val imageText = if (enhancedPrompt != rawPrompt) {
            "🎨 **Generated Image**\n\n*Enhanced Prompt:* \"$enhancedPrompt\""
        } else {
            "🎨 **Generated Image**\n\n*Prompt:* \"$rawPrompt\""
        }

        // Save AI response with the generated image link
        repository.insertMessage(
            ChatMessage(
                sessionId = sessionId,
                role = "model",
                text = imageText,
                generatedImageUrl = generatedUrl,
                isImageGeneration = true
            )
        )
    }

    // Memory extraction routine to store core user context facts
    private fun triggerMemoryExtraction(sessionId: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val apiKey = getEffectiveApiKey()
            if (apiKey.isEmpty()) return@launch

            try {
                val messages = repository.getMessagesForSession(sessionId).first()
                if (messages.size < 4) return@launch // Only run after some back and forth

                // Format messages to extract facts from
                val chatLog = messages.joinToString("\n") { "${it.role}: ${it.text}" }

                val memoryPrompt = GenerateContentRequest(
                    contents = listOf(
                        GeminiContent(
                            role = "user",
                            parts = listOf(
                                GeminiPart(
                                    text = "Based on the conversation history below, extract 2-4 key bullet points listing " +
                                           "personal facts, homework assignments, or engineering goals we should remember about " +
                                           "this user (e.g., 'Name is Siddh', 'Working on high school physics homework', 'Developing a Kotlin app'). " +
                                           "Focus only on persistent user traits or long-term goals. Return ONLY the bullet points. " +
                                           "If no key user facts can be extracted, return nothing. " +
                                           "Conversation:\n$chatLog"
                                )
                            )
                        )
                    ),
                    generationConfig = GeminiGenerationConfig(temperature = 0.5f)
                )

                val response = GeminiClient.service.generateContent("gemini-3.5-flash", apiKey, memoryPrompt)
                val newMemory = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text?.trim()
                
                if (!newMemory.isNullOrEmpty() && !newMemory.contains("Error", ignoreCase = true)) {
                    repository.updateSessionMemory(sessionId, newMemory)
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Memory extraction failed", e)
            }
        }
    }
}
