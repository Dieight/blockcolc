package com.blockcolc.updates

/** Installer identity, never the selected channel or an available download. */
data class BriefBuild(val version: String, val code: Int) {
    init {
        require(code > 0 && UpdatePolicy.isVersion(version))
    }
}

/**
 * One local high-water mark. A blocked presentation stays pending across
 * process death, but never carries across installs of a different version.
 */
data class BriefReceipt(val highest: BriefBuild, val pending: Boolean) {
    fun encode(firstInstallTime: Long) =
        "$firstInstallTime/${highest.code}/${highest.version}/${if (pending) 1 else 0}"

    companion object {
        fun observe(
            saved: String?,
            installed: BriefBuild,
            hasBrief: Boolean,
            existingWorkspace: Boolean,
            firstInstallTime: Long,
            lastUpdateTime: Long,
        ): BriefReceipt {
            // Older releases did not record their version. A replacement AND
            // an initialized workspace are needed; a new install restoring a
            // backup, or an unreadable receipt, is not evidence of an upgrade.
            if (saved == null) {
                val migrated = existingWorkspace && firstInstallTime > 0 && lastUpdateTime > firstInstallTime
                return BriefReceipt(installed, migrated && hasBrief)
            }
            // A restored preference file from another installation is not
            // an upgrade receipt. Do not fall back to the migration heuristic.
            val old = decode(saved, firstInstallTime) ?: return BriefReceipt(installed, false)
            if (old.highest == installed) return old.copy(pending = old.pending && hasBrief)
            val higherVersion = UpdatePolicy.compare(installed.version, old.highest.version) > 0
            val higherCode = installed.code > old.highest.code
            return BriefReceipt(
                BriefBuild(
                    if (higherVersion) installed.version else old.highest.version,
                    maxOf(installed.code, old.highest.code),
                ),
                higherVersion && higherCode && hasBrief,
            )
        }

        private fun decode(text: String, firstInstallTime: Long): BriefReceipt? {
            if (text.length > 80 || firstInstallTime <= 0) return null
            val parts = text.split('/')
            if (parts.size != 4 || parts[0].toLongOrNull() != firstInstallTime) return null
            val code = parts[1].toIntOrNull() ?: return null
            if (code <= 0 || !UpdatePolicy.isVersion(parts[2])) return null
            return BriefReceipt(BriefBuild(parts[2], code), parts[3] == "1")
                .takeIf { it.encode(firstInstallTime) == text }
        }
    }
}

enum class BriefKind(val zh: String, val en: String) {
    NEW("新增", "New"),
    IMPROVED("改进", "Improved"),
    EXPERIENCE_FIX("修复", "Fixed"),
}

data class BriefCopy(val title: String, val sentence: String)
data class BriefItem(val kind: BriefKind, val zh: BriefCopy, val en: BriefCopy)

/** The two translations share one ordering and category by construction. */
data class UpdateBrief(val build: BriefBuild, val items: List<BriefItem>) {
    // Reject the entire entry rather than silently publishing partial or
    // mismatched copy. The checked-in catalog is also exercised by host CI.
    fun forInstall(installed: BriefBuild): UpdateBrief? = takeIf {
        build == installed && items.size in 1..3 &&
            items.distinctBy { it.zh.title }.size == items.size &&
            items.distinctBy { it.en.title.lowercase() }.size == items.size &&
            items.all { valid(it.zh, chinese = true) && valid(it.en, chinese = false) }
    }

    private fun valid(copy: BriefCopy, chinese: Boolean): Boolean {
        val (title, sentence) = copy
        if (chinese) {
            if (title.length !in 2..14 || sentence.length !in 6..48 ||
                !zhTitle.matches(title) || !zhSentence.matches(sentence) ||
                !han.containsMatchIn(title) || !han.containsMatchIn(sentence)) return false
        } else {
            if (title.length !in 3..44 || sentence.length !in 8..120 ||
                !enTitle.matches(title) || !enSentence.matches(sentence)) return false
        }
        return listOf(title, sentence).none {
            it != it.trim() || "  " in it || internalCopy.containsMatchIn(it) ||
                nonEditorial.containsMatchIn(it) || digest.containsMatchIn(it)
        }
    }

    private companion object {
        val han = Regex("[\u4E00-\u9FFF]")
        val zhTitle = Regex("[\u4E00-\u9FFFA-Za-z0-9 ]+")
        val zhSentence = Regex("[\u4E00-\u9FFFA-Za-z0-9 ，、：「」“”《》（）]+。")
        val enTitle = Regex("[A-Za-z0-9][A-Za-z0-9 '’\\-]*")
        val enSentence = Regex("[A-Z0-9][A-Za-z0-9 ,'’:\\-]+[a-zA-Z0-9’']\\.")
        val digest = Regex("(?<![a-zA-Z0-9])[a-fA-F0-9]{7,}(?![a-zA-Z0-9])")
        val internalCopy = Regex(
            "(?i)(?<![a-z])(?:todo|tbd|wip|fixme|placeholder|ci|pr|apk|api|sha(?:256)?|github|gradle|kotlin|" +
                "compose|sql(?:ite)?|jwt|commits?|build number|deploy(?:ment)?|pipeline|refactor(?:ed)?|dependencies|" +
                "dependency|tests?|testing|debug|user id|account id|password|token|coming soon|stay tuned|" +
                "best ever|bug fixes|performance improvements)(?![a-z])"
        )
        val nonEditorial = Regex(
            "占位|待补|待定|待办|即将|敬请期待|下个版本|计划推出|重磅|震撼|全网|全新升级|若干问题|" +
                "常规修复|优化体验|提升稳定性|流水线|构建号|编译|部署|依赖|单测|测试|调试|重构|代码提交|密钥|令牌|账号编号"
        )
    }
}
