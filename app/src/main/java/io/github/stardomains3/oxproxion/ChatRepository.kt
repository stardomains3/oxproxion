package io.github.stardomains3.oxproxion

import androidx.lifecycle.LiveData

class ChatRepository(private val chatDao: ChatDao) {

    val allSessions: LiveData<List<ChatSession>> = chatDao.getAllSessions()

    suspend fun getMessagesForSession(sessionId: Long): List<ChatMessage> {
        return chatDao.getMessagesForSession(sessionId)
    }

    suspend fun getSessionById(sessionId: Long): ChatSession? {
        return chatDao.getSessionById(sessionId)
    }

    suspend fun insertSessionAndMessages(session: ChatSession, messages: List<ChatMessage>) {
        chatDao.insertSessionAndMessages(session, messages)
    }

    suspend fun updateSessionTitle(sessionId: Long, newTitle: String) {
        chatDao.updateSessionTitle(sessionId, newTitle)
    }

    suspend fun deleteSession(sessionId: Long) {
        chatDao.deleteSession(sessionId)
    }

    // New method to get the next available session ID (max + 1, or 1 if none)
    suspend fun getNextSessionId(): Long {
        val maxId = chatDao.getMaxSessionId() ?: 0L
        return maxId + 1
    }

    suspend fun getAllSessionsWithMessages(): List<SessionWithMessages> {
        return chatDao.getAllSessionsWithMessages()
    }
    suspend fun searchSessions(query: String): List<ChatSession> {
        val sessionIds = chatDao.searchSessionIds("%$query%")
        return sessionIds.mapNotNull { chatDao.getSessionById(it) }
    }

    // --- Chat Embeddings ---
    suspend fun insertEmbedding(embedding: ChatEmbedding) {
        chatDao.insertEmbedding(embedding)
    }

    suspend fun getAllEmbeddings(): List<ChatEmbedding> {
        return chatDao.getAllEmbeddings()
    }

    suspend fun getUnembeddedSessionIds(): List<Long> {
        return chatDao.getUnembeddedSessionIds()
    }

    suspend fun getDistinctEmbeddingModels(): List<String> {
        return chatDao.getDistinctEmbeddingModels()
    }

    suspend fun getSessionCount(): Int = chatDao.getSessionCount()

    suspend fun getEmbeddingCount(): Int = chatDao.getEmbeddingCount()

    suspend fun deleteAllEmbeddings() {
        chatDao.deleteAllEmbeddings()
    }

    suspend fun deleteAllSessions() {
        chatDao.deleteAllSessions()
        chatDao.deleteAllEmbeddings()
    }

    /**
     * Hybrid search combining semantic cosine similarity (for chats embedded with the
     * current model) and keyword LIKE matching (for unembedded chats and exact-match boosts).
     * Chats matching both semantic and keyword search receive a score boost.
     */
    suspend fun hybridSearchSessions(
        query: String,
        queryEmbedding: FloatArray?,
        currentEmbeddingModel: String?,
        similarityThreshold: Float = 0.35f,
        dualMatchBoost: Float = 0.25f,
        keywordFallbackScore: Float = 0.35f
    ): List<ChatSession> {
        val keywordMatchIds = chatDao.searchSessionIds("%$query%").toSet()

        if (queryEmbedding == null || queryEmbedding.isEmpty() || currentEmbeddingModel.isNullOrBlank()) {
            return keywordMatchIds.mapNotNull { chatDao.getSessionById(it) }
        }

        val matchingEmbeddings = chatDao.getAllEmbeddings()
            .filter { it.embeddingModel == currentEmbeddingModel }

        val scoredIds = mutableMapOf<Long, Float>()

        for (item in matchingEmbeddings) {
            val vec = ChatEmbedding.bytesToFloats(item.embedding)
            val sim = ChatEmbedding.cosineSimilarity(queryEmbedding, vec)
            if (sim >= similarityThreshold) {
                val boost = if (item.sessionId in keywordMatchIds) dualMatchBoost else 0f
                scoredIds[item.sessionId] = sim + boost
            }
        }

        // Include keyword matches that didn't pass the semantic threshold (or aren't embedded yet)
        for (id in keywordMatchIds) {
            if (id !in scoredIds) {
                scoredIds[id] = keywordFallbackScore
            }
        }

        return scoredIds.entries
            .sortedByDescending { it.value }
            .mapNotNull { chatDao.getSessionById(it.key) }
    }
}