package com.barberflow.app.data

object PreferenceStoreForTest {
    suspend fun walkIn(db: AppDatabase, enabled: Boolean) {
        db.dao().saveConversationPreferences((db.dao().conversationPreferences() ?: ConversationPreferencesEntity()).copy(walkInOnly = enabled))
    }
}
