package dev.clipsync.data.db

import org.junit.Assert.assertEquals
import org.junit.Test

class EntitySchemaTest {
    private fun fields(c: Class<*>): Map<String, String> =
        c.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) && !it.isSynthetic }
            .associate { it.name to it.type.name }

    @Test fun session() = assertEquals(
        mapOf("id" to "long", "project" to "java.lang.String", "startedAt" to "long", "endedAt" to "java.lang.Long"),
        fields(Session::class.java),
    )

    @Test fun taggedItem() = assertEquals(
        mapOf(
            "id" to "long", "mediaStoreId" to "long", "contentUri" to "java.lang.String",
            "displayName" to "java.lang.String", "sizeBytes" to "long", "dateAddedMillis" to "long",
            "mimeType" to "java.lang.String", "durationMs" to "java.lang.Long", "project" to "java.lang.String",
            "sessionId" to "java.lang.Long", "state" to ItemState::class.java.name, "bytesUploaded" to "long",
            "attempts" to "int", "lastError" to "java.lang.String", "uploadedAt" to "java.lang.Long",
            "routeUsed" to "java.lang.String", "sourcePending" to "boolean", "phoneDeleted" to "boolean",
        ),
        fields(TaggedItem::class.java),
    )

    @Test fun exclusion() = assertEquals(mapOf("mediaStoreId" to "long"), fields(Exclusion::class.java))

    @Test fun projectCacheEntry() = assertEquals(
        mapOf(
            "name" to "java.lang.String", "fileCount" to "int", "lastModified" to "long",
            "refreshedAt" to "long", "pendingCreate" to "boolean",
        ),
        fields(ProjectCacheEntry::class.java),
    )

    @Test fun itemStateOrder() =
        assertEquals(listOf(ItemState.QUEUED, ItemState.UPLOADING, ItemState.DONE, ItemState.FAILED), ItemState.entries)

    @Test fun taggedItemNonNullFieldsRejectNull() {
        val ctor = TaggedItem::class.java.declaredConstructors.first { !it.isSynthetic && it.parameterCount == 18 }
        val nonNullRefs = setOf(3, 2, 6, 8, 10) // displayName, contentUri, mimeType, project, state
        for (i in nonNullRefs) {
            val args = arrayOf<Any?>(0L, 1L, "u", "n", 1L, 1L, "m", null, "p", null, ItemState.QUEUED, 0L, 0, null, null, null, false, false)
            args[i] = null
            val ex = runCatching { ctor.newInstance(*args) }.exceptionOrNull()
            assertEquals("param $i", NullPointerException::class.java, ex?.cause?.javaClass)
        }
    }
}
