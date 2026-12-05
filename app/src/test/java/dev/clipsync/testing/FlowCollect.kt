package dev.clipsync.testing

import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.fail

/** Holds a collector open across mutations and returns the live list of emissions. */
fun <T> TestScope.collecting(flow: Flow<T>): MutableList<T> {
    val seen = Collections.synchronizedList(mutableListOf<T>())
    backgroundScope.launch(Dispatchers.Default) { flow.collect { seen += it } }
    return seen
}

suspend fun <T> MutableList<T>.awaitLatest(expected: T) {
    val deadline = System.currentTimeMillis() + 5000
    while (System.currentTimeMillis() < deadline) {
        if (synchronized(this) { lastOrNull() == expected }) return
        withContext(Dispatchers.Default) { delay(10) }
    }
    assertEquals(expected, synchronized(this) { lastOrNull() })
}

/** Waits until the latest emission satisfies [predicate] and returns it; fails with the last value on timeout. */
suspend fun <T> MutableList<T>.awaitLast(predicate: (T) -> Boolean): T {
    val deadline = System.currentTimeMillis() + 5000
    while (System.currentTimeMillis() < deadline) {
        val last = synchronized(this) { lastOrNull() }
        if (synchronized(this) { isNotEmpty() } && predicate(last as T)) return last
        withContext(Dispatchers.Default) { delay(10) }
    }
    fail("no emission matched; last was ${synchronized(this) { lastOrNull() }}")
    throw AssertionError()
}
