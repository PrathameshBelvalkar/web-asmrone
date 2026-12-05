package app.echo.data.repository

import app.echo.data.db.AskChatEntity
import app.echo.data.db.AskTurnEntity
import app.echo.data.db.EchoDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine

/** One stored Ask Nekohub turn: the question, and the answer as `:app` encoded it. */
data class StoredAskTurn(val question: String, val answer: String)

/** One stored chat (AI.7), newest first in [AskChatRepository.chats]. */
data class StoredAskChat(
    val id: Long,
    val title: String,
    val sections: List<String>,
    val note: String?,
    val updatedAt: Long,
    val turns: List<StoredAskTurn>,
)

/** Ask Nekohub's chats on the device ("Keep chats on this device"). Cleared by S.7 Clear all data. */
interface AskChatRepository {
    val chats: Flow<List<StoredAskChat>>
    suspend fun save(chat: StoredAskChat)
    suspend fun delete(id: Long)
    suspend fun deleteAll()
}

class RoomAskChatRepository(db: EchoDatabase) : AskChatRepository {
    private val dao = db.askChats()

    override val chats: Flow<List<StoredAskChat>> = combine(dao.chats(), dao.turns()) { chats, turns ->
        val byChat = turns.groupBy { it.chatId }
        chats.map { c ->
            StoredAskChat(
                id = c.id,
                title = c.title,
                sections = c.sections.split(',').filter { it.isNotBlank() },
                note = c.note,
                updatedAt = c.updatedAt,
                turns = byChat[c.id].orEmpty().sortedBy { it.position }.map { StoredAskTurn(it.question, it.answer) },
            )
        }
    }

    override suspend fun save(chat: StoredAskChat) = dao.save(
        AskChatEntity(chat.id, chat.title, chat.sections.joinToString(","), chat.note, chat.updatedAt),
        chat.turns.mapIndexed { i, t -> AskTurnEntity(chat.id, i, t.question, t.answer) },
    )

    override suspend fun delete(id: Long) = dao.delete(id)
    override suspend fun deleteAll() = dao.deleteAll()
}

/** In memory, for tests and previews. */
class MemoryAskChatRepository : AskChatRepository {
    private val state = MutableStateFlow<List<StoredAskChat>>(emptyList())
    override val chats: Flow<List<StoredAskChat>> = state
    override suspend fun save(chat: StoredAskChat) {
        state.value = (state.value.filterNot { it.id == chat.id } + chat).sortedByDescending { it.updatedAt }
    }
    override suspend fun delete(id: Long) { state.value = state.value.filterNot { it.id == id } }
    override suspend fun deleteAll() { state.value = emptyList() }
}
