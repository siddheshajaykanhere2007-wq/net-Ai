package com.example.data

import kotlinx.coroutines.flow.Flow

class ChatRepository(private val chatDao: ChatDao) {
    val allSessions: Flow<List<ChatSession>> = chatDao.getAllSessions()

    fun getMessagesForSession(sessionId: Int): Flow<List<ChatMessage>> {
        return chatDao.getMessagesForSession(sessionId)
    }

    suspend fun getSessionById(sessionId: Int): ChatSession? {
        return chatDao.getSessionById(sessionId)
    }

    suspend fun createSession(title: String): Long {
        return chatDao.insertSession(ChatSession(title = title))
    }

    suspend fun updateSessionTitle(sessionId: Int, title: String) {
        chatDao.updateSessionTitle(sessionId, title)
    }

    suspend fun updateSessionMemory(sessionId: Int, memory: String) {
        chatDao.updateSessionMemory(sessionId, memory)
    }

    suspend fun deleteSession(sessionId: Int) {
        chatDao.deleteSessionById(sessionId)
    }

    suspend fun insertMessage(message: ChatMessage): Long {
        return chatDao.insertMessage(message)
    }

    suspend fun deleteMessage(message: ChatMessage) {
        chatDao.deleteMessage(message)
    }
}
