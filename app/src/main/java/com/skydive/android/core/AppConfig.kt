package com.skydive.android.core

import android.content.Context

object AppConfig {
    private const val PREFS = "skydive_settings"
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun routingMode(context: Context) = runCatching {
        RoutingMode.valueOf(prefs(context).getString("routing", RoutingMode.AUTO.name)!!)
    }.getOrDefault(RoutingMode.AUTO)

    fun setRoutingMode(context: Context, mode: RoutingMode) =
        prefs(context).edit().putString("routing", mode.name).apply()

    fun provider(context: Context) = runCatching {
        Provider.valueOf(prefs(context).getString("provider", Provider.GEMINI.name)!!)
    }.getOrDefault(Provider.GEMINI)

    fun setProvider(context: Context, provider: Provider) =
        prefs(context).edit().putString("provider", provider.name).apply()

    fun apiKey(context: Context) = prefs(context).getString("api_key", "").orEmpty()
    fun setApiKey(context: Context, value: String) = prefs(context).edit().putString("api_key", value).apply()
    fun model(context: Context) = prefs(context).getString("model", "gemini-2.5-flash").orEmpty()
    fun setModel(context: Context, value: String) = prefs(context).edit().putString("model", value).apply()
    fun vision(context: Context) = prefs(context).getBoolean("vision", true)
    fun setVision(context: Context, value: Boolean) = prefs(context).edit().putBoolean("vision", value).apply()
    fun coordinateGrid(context: Context) = prefs(context).getBoolean("coordinate_grid", true)
    fun setCoordinateGrid(context: Context, value: Boolean) =
        prefs(context).edit().putBoolean("coordinate_grid", value).apply()

    fun localEngine(context: Context) = runCatching {
        LocalEngine.valueOf(prefs(context).getString("local_engine", LocalEngine.GGUF_SERVER.name)!!)
    }.getOrDefault(LocalEngine.GGUF_SERVER)

    fun setLocalEngine(context: Context, engine: LocalEngine) =
        prefs(context).edit().putString("local_engine", engine.name).apply()

    fun localUrl(context: Context) =
        prefs(context).getString("local_url", "http://127.0.0.1:8080/v1/chat/completions").orEmpty()

    fun setLocalUrl(context: Context, value: String) = prefs(context).edit().putString("local_url", value).apply()
    fun localModel(context: Context) = prefs(context).getString("local_model", "local-model").orEmpty()
    fun setLocalModel(context: Context, value: String) = prefs(context).edit().putString("local_model", value).apply()
    fun maxSteps(context: Context) = prefs(context).getInt("max_steps", 25).coerceIn(5, 25)
    fun setMaxSteps(context: Context, value: Int) = prefs(context).edit().putInt("max_steps", value.coerceIn(5, 25)).apply()
    fun modelUri(context: Context) = prefs(context).getString("model_uri", null)
    fun setModelUri(context: Context, value: String) = prefs(context).edit().putString("model_uri", value).apply()
}
