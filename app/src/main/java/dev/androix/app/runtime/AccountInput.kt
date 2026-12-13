package dev.androix.app.runtime

object AccountInput {
    fun validUsername(value: String) = value.matches(Regex("[a-z][a-z0-9_-]{0,30}")) &&
        value !in setOf("root", "daemon", "bin", "sys", "sync", "games", "man", "lp", "mail", "news", "uucp", "proxy", "www-data", "backup", "list", "irc", "nobody", "messagebus", "polkitd", "_apt")
    fun validPassword(value: String) = value.length in 8..128 && value.none { it == '\n' || it == '\r' || it == '\u0000' }
}
