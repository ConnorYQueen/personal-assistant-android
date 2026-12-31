package app.york

/** A company whose models can run the phone directly. All but Anthropic speak the OpenAI-style chat API. */
enum class Provider(val label: String, val who: String, val base: String?, val keys: String) {
    ANTHROPIC("Anthropic (Claude)", "Claude", null, "platform.claude.com"),
    OPENAI("OpenAI", "OpenAI", "https://api.openai.com/v1", "platform.openai.com"),
    GOOGLE("Google (Gemini)", "Google", "https://generativelanguage.googleapis.com/v1beta/openai", "aistudio.google.com"),
    OPENROUTER("OpenRouter", "OpenRouter", "https://openrouter.ai/api/v1", "openrouter.ai/keys"),
    XAI("xAI (Grok)", "xAI", "https://api.x.ai/v1", "console.x.ai"),
    GROQ("Groq", "Groq", "https://api.groq.com/openai/v1", "console.groq.com"),
    DEEPSEEK("DeepSeek", "DeepSeek", "https://api.deepseek.com", "platform.deepseek.com"),
    MISTRAL("Mistral", "Mistral", "https://api.mistral.ai/v1", "console.mistral.ai"),
    CUSTOM("Another provider", "Your provider", null, "");

    companion object {
        /** Only encrypted addresses, and nothing that could hide where the key really goes. */
        fun address(typed: String): String? {
            val text = typed.trim().trimEnd('/').removeSuffix("/chat/completions").let { if ("://" in it) it else "https://$it" }
            val uri = try { java.net.URI(text) } catch (_: Exception) { return null }
            return text.takeIf { uri.scheme == "https" && !uri.host.isNullOrBlank() && '.' in uri.host && uri.userInfo == null && uri.query == null && uri.fragment == null && it.length <= 300 }
        }
    }
}
