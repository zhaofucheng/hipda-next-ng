package net.jejer.hipda.data.settings

/**
 * 帖子详情顶栏与右上角「…」菜单的统一操作枚举。
 * 顺序即菜单内展示顺序；默认固定 [READ_LATER] 与 [TYPOGRAPHY]，上限 [MAX_PINNED_COUNT] 个。
 */
enum class ThreadTopBarAction(val id: String) {
    READ_LATER("read_later"),
    TYPOGRAPHY("typography"),
    REFRESH("refresh"),
    SEARCH_THREAD("search_thread"),
    AUTHOR_ONLY("author_only"),
    FAVORITE("favorite"),
    EXPORT("export"),
    ATTENTION("attention"),
    COPY_LINK("copy_link"),
    OPEN_IN_BROWSER("open_in_browser"),
    SHARE("share"),
    ;

    companion object {
        const val MAX_PINNED_COUNT: Int = 3
        const val EMPTY_SENTINEL: String = "none"
        val DEFAULT_PINNED: List<ThreadTopBarAction> = listOf(READ_LATER, TYPOGRAPHY)
        private val byId = entries.associateBy { it.id }

        fun encode(actions: List<ThreadTopBarAction>): String {
            val clean = actions.distinct().take(MAX_PINNED_COUNT)
            return if (clean.isEmpty()) EMPTY_SENTINEL else clean.joinToString(",") { it.id }
        }

        fun decode(raw: String?): List<ThreadTopBarAction> {
            if (raw == null) return DEFAULT_PINNED
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return DEFAULT_PINNED
            if (trimmed == EMPTY_SENTINEL) return emptyList()
            return trimmed.split(',')
                .mapNotNull { byId[it.trim()] }
                .distinct()
                .take(MAX_PINNED_COUNT)
        }
    }
}
