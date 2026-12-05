package dev.clipsync.app

import android.content.Context

/** Caches one value per [AppGraph] identity; a different graph from [AppGraphs.get] rebuilds it. */
class PerGraph<T : Any>(private val build: (AppGraph, Context) -> T) {
    private val lock = Any()
    private var installed: T? = null
    private var cached: T? = null
    private var cachedGraph: AppGraph? = null

    fun get(context: Context): T = synchronized(lock) {
        installed?.let { return it }
        val graph = AppGraphs.get(context)
        val value = cached
        if (value != null && cachedGraph === graph) return value
        build(graph, context.applicationContext).also {
            cached = it
            cachedGraph = graph
        }
    }

    fun install(value: T) {
        synchronized(lock) { installed = value }
    }

    fun reset() {
        synchronized(lock) {
            installed = null
            cached = null
            cachedGraph = null
        }
    }
}
