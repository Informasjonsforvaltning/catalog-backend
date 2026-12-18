package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.testsupport.fake.FAKE_RESOURCE
import no.fdk.catalogbackend.testsupport.fake.FakeResourceMetadata
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Tag("unit")
class SearchIndexInitializerTest {
    private val registry = mock<ResourceRegistry> {
        on { resourceTypes } doReturn listOf(FAKE_RESOURCE)
        on { metadata(FAKE_RESOURCE) } doReturn FakeResourceMetadata()
    }
    private val manager = mock<SearchIndexManager>()
    private val initializer = SearchIndexInitializer(registry, manager)

    @Test
    fun `a missing index is created`() {
        whenever(manager.aliasTargets(FAKE_RESOURCE)).thenReturn(emptySet())
        whenever(manager.createIfMissing(FAKE_RESOURCE)).thenReturn(true)

        assertTrue(initializer.ensureIndices())
        verify(manager).createIfMissing(FAKE_RESOURCE)
    }

    @Test
    fun `an index of another mapping is left in place`() {
        whenever(manager.aliasTargets(FAKE_RESOURCE)).thenReturn(setOf("stale"))
        whenever(manager.isCurrent(FAKE_RESOURCE)).thenReturn(false)

        assertTrue(initializer.ensureIndices())
        verify(manager, never()).createIfMissing(FAKE_RESOURCE)
        verify(manager, never()).rebuild(FAKE_RESOURCE)
    }

    @Test
    fun `every tick checks again, so an unreachable Elasticsearch is retried and a lost index is recreated`() {
        whenever(manager.aliasTargets(FAKE_RESOURCE))
            .doThrow(IllegalStateException("down"))
            .thenReturn(emptySet())
            .thenReturn(setOf("current"))
            .thenReturn(emptySet())
        whenever(manager.isCurrent(FAKE_RESOURCE)).thenReturn(true)
        whenever(manager.createIfMissing(FAKE_RESOURCE)).thenReturn(true)
        val schedule = SearchIndexInitializerSchedule(initializer)

        repeat(4) { schedule.run() }

        verify(manager, times(4)).aliasTargets(FAKE_RESOURCE)
        verify(manager, times(2)).createIfMissing(FAKE_RESOURCE)
    }

    @Test
    fun `an index another instance is creating is retried`() {
        whenever(manager.aliasTargets(FAKE_RESOURCE)).thenReturn(emptySet())
        whenever(manager.createIfMissing(FAKE_RESOURCE)).thenReturn(false)

        assertFalse(initializer.ensureIndices())
    }
}
