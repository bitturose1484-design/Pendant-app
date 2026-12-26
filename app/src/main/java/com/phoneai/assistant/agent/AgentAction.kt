package com.phoneai.assistant.agent

data class AgentAction(
    val type: Type,
    val argument: String = "",
    val params: Map<String, String> = emptyMap(),
    val thought: String = "",
) {
    fun param(key: String, fallback: String = ""): String = params[key] ?: fallback

    enum class Type {
        // Information & screen inspection
        HELP,
        READ_SCREEN,
        READ_SCREEN_OCR,
        SUMMARIZE_SCREEN,
        LIST_CONTROLS,
        DEVICE_STATUS,
        LIST_APPS,

        // UI automation
        TAP,
        LONG_PRESS,
        TYPE,
        CLEAR_FIELD,
        PASTE,
        COPY_SCREEN,
        SCROLL,
        SCROLL_TO,
        WAIT,

        // System navigation & global actions
        HOME,
        BACK,
        RECENTS,
        NOTIFICATIONS,
        QUICK_SETTINGS,
        TAKE_SCREENSHOT,
        LOCK_SCREEN,

        // Apps, settings & web
        OPEN_APP,
        OPEN_WIFI,
        OPEN_BLUETOOTH,
        OPEN_SETTINGS,
        OPEN_SETTINGS_PAGE,
        OPEN_URL,
        SEARCH_WEB,
        OPEN_MAPS,

        // Notifications
        READ_NOTIFICATIONS,
        REPLY_NOTIFICATION,
        DISMISS_NOTIFICATION,
        OPEN_NOTIFICATION,

        // Contacts, phone, SMS, email, share
        FIND_CONTACT,
        CALL,
        READ_SMS,
        SEND_SMS,
        COMPOSE_EMAIL,
        SHARE_TEXT,

        // Calendar, alarms & timers
        READ_CALENDAR,
        CREATE_EVENT,
        SET_ALARM,
        SET_TIMER,

        // Hardware, audio, clipboard & media files
        FLASHLIGHT,
        VOLUME,
        MEDIA_CONTROL,
        READ_CLIPBOARD,
        WRITE_CLIPBOARD,
        SEARCH_MEDIA,
        START_CAPTURE,
        STOP_CAPTURE,
        CAPTURE_STATUS,

        // Memory, routines & answers
        SAVE_MEMORY,
        READ_MEMORY,
        RUN_ROUTINE,
        SAVE_ROUTINE,
        CHAT_REPLY,
        UNKNOWN,
    }
}
