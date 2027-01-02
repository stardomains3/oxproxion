package io.github.stardomains3.oxproxion

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

@Entity(
    tableName = "chat_embeddings",
    foreignKeys = [ForeignKey(
        entity = ChatSession::class,
        parentColumns = ["id"],
        childColumns = ["sessionId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class ChatEmbedding(
    @PrimaryKey
    val sessionId: Long,
    val embedding: ByteArray,
    val embeddingModel: String,
    val embeddedAt: Long = System.currentTimeMillis()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ChatEmbedding) return false
        return sessionId == other.sessionId &&
                embedding.contentEquals(other.embedding) &&
                embeddingModel == other.embeddingModel &&
                embeddedAt == other.embeddedAt
    }

    override fun hashCode(): Int {
        var result = sessionId.hashCode()
        result = 31 * result + embedding.contentHashCode()
        result = 31 * result + embeddingModel.hashCode()
        result = 31 * result + embeddedAt.hashCode()
        return result
    }

    companion object {
        fun floatsToBytes(values: FloatArray): ByteArray {
            val buffer = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (v in values) {
                buffer.putFloat(v)
            }
            return buffer.array()
        }

        fun bytesToFloats(bytes: ByteArray): FloatArray {
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val result = FloatArray(bytes.size / 4)
            for (i in result.indices) {
                result[i] = buffer.getFloat()
            }
            return result
        }

        fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
            if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
            var dot = 0f
            var normA = 0f
            var normB = 0f
            for (i in a.indices) {
                dot += a[i] * b[i]
                normA += a[i] * a[i]
                normB += b[i] * b[i]
            }
            val denom = sqrt(normA) * sqrt(normB)
            return if (denom == 0f) 0f else dot / denom
        }
    }
}
