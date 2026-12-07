package no.fdk.catalogbackend.core.spi

import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@Tag("unit")
class ResourceRegistryTest {
    private val typeA = ResourceType("A")
    private val typeB = ResourceType("B")

    private fun store(type: ResourceType) = mock<ResourceStore> { on { resourceType } doReturn type }

    private fun versionStore(type: ResourceType) = mock<ResourceVersionStore> { on { resourceType } doReturn type }

    private fun metadata(type: ResourceType, pathSegment: String = type.key.lowercase()) = mock<ResourceTypeMetadata> {
        on { resourceType } doReturn type
        on { this.pathSegment } doReturn pathSegment
    }

    private fun mapper(type: ResourceType) = mock<ResourceMapper<Any, Any>> { on { resourceType } doReturn type }

    private fun rdfWriter(type: ResourceType) = mock<ResourceRdfWriter> { on { resourceType } doReturn type }

    private fun registry(
        stores: List<ResourceStore> = listOf(store(typeA)),
        versionStores: List<ResourceVersionStore> = listOf(versionStore(typeA)),
        metadata: List<ResourceTypeMetadata> = listOf(metadata(typeA)),
        mappers: List<ResourceMapper<*, *>> = listOf(mapper(typeA)),
        rdfWriters: List<ResourceRdfWriter> = listOf(rdfWriter(typeA)),
    ) = ResourceRegistry(stores, versionStores, metadata, mappers, rdfWriters)

    @Test
    fun `a fully registered type is resolvable`() {
        val registry = registry()

        assertEquals(listOf(typeA), registry.resourceTypes)
        assertEquals(typeA, registry.store(typeA).resourceType)
        assertEquals(typeA, registry.versionStore(typeA).resourceType)
        assertEquals(typeA, registry.metadata(typeA).resourceType)
        assertEquals(typeA, registry.mapper(typeA).resourceType)
        assertEquals(typeA, registry.rdfWriter(typeA).resourceType)
        assertEquals(typeA, registry.resourceTypeForPathSegment("a"))
    }

    @Test
    fun `a type missing its mapper fails startup and names what is missing`() {
        val exception = assertFailsWith<IllegalArgumentException> {
            registry(mappers = emptyList())
        }

        assertEquals("Incomplete resource type registration: A is missing mapper", exception.message)
    }

    @Test
    fun `a type missing its version store fails startup`() {
        val exception = assertFailsWith<IllegalArgumentException> {
            registry(versionStores = emptyList())
        }

        assertEquals("Incomplete resource type registration: A is missing version store", exception.message)
    }

    @Test
    fun `a type missing its rdf writer fails startup`() {
        val exception = assertFailsWith<IllegalArgumentException> {
            registry(rdfWriters = emptyList())
        }

        assertEquals("Incomplete resource type registration: A is missing rdf writer", exception.message)
    }

    @Test
    fun `a type contributing only a mapper fails startup`() {
        val exception = assertFailsWith<IllegalArgumentException> {
            ResourceRegistry(emptyList(), emptyList(), emptyList(), listOf(mapper(typeA)), emptyList())
        }

        assertTrue(exception.message!!.contains("A is missing store, version store, metadata"))
        assertTrue(exception.message!!.contains("rdf writer"))
    }

    @Test
    fun `two types claiming the same key fail startup`() {
        val exception = assertFailsWith<IllegalArgumentException> {
            registry(stores = listOf(store(typeA), store(typeA)))
        }

        assertEquals("More than one store registered for resource type(s) A", exception.message)
    }

    @Test
    fun `two types claiming the same path segment fail startup`() {
        val exception = assertFailsWith<IllegalArgumentException> {
            registry(
                stores = listOf(store(typeA), store(typeB)),
                versionStores = listOf(versionStore(typeA), versionStore(typeB)),
                metadata = listOf(metadata(typeA, "shared"), metadata(typeB, "shared")),
                mappers = listOf(mapper(typeA), mapper(typeB)),
                rdfWriters = listOf(rdfWriter(typeA), rdfWriter(typeB)),
            )
        }

        assertEquals("More than one resource type registered for path segment(s) shared", exception.message)
    }

    @Test
    fun `an unregistered type is rejected at lookup`() {
        val registry = registry()

        assertFailsWith<IllegalArgumentException> { registry.store(typeB) }
    }

    @Test
    fun `no registered types at all is allowed`() {
        val registry = ResourceRegistry(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())

        assertTrue(registry.resourceTypes.isEmpty())
        assertTrue(registry.stores().isEmpty())
    }

    @Test
    fun `stores are exposed for fan-out across every type`() {
        val entity = mock<CatalogResourceEntity>()
        val storeA = mock<ResourceStore> {
            on { resourceType } doReturn typeA
            on { findAll("catalog") } doReturn listOf(entity)
        }
        val registry = ResourceRegistry(
            listOf(storeA, store(typeB)),
            listOf(versionStore(typeA), versionStore(typeB)),
            listOf(metadata(typeA), metadata(typeB)),
            listOf(mapper(typeA), mapper(typeB)),
            listOf(rdfWriter(typeA), rdfWriter(typeB)),
        )

        assertEquals(listOf(typeA, typeB), registry.resourceTypes)
        assertEquals(2, registry.stores().size)
    }
}
