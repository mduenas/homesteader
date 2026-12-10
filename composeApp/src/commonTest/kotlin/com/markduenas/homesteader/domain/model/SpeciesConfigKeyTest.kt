package com.markduenas.homesteader.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Animal species keys ("pig") differ from stored config keys ("pigs").
 * Auto reminders look configs up by key, so every species with breeding
 * data must resolve to an existing default config.
 */
class SpeciesConfigKeyTest {

    private val defaultKeys = DefaultSpeciesConfigs.ALL_DEFAULTS.map { it.speciesKey }.toSet()

    @Test
    fun `every species with a gestation period maps to a default config`() {
        Species.entries
            .filter { it.defaultGestationDays != null && it != Species.DONKEY }
            .forEach { species ->
                val key = assertNotNull(DefaultSpeciesConfigs.configKeyFor(species), "$species has no config key")
                assertEquals(true, key in defaultKeys, "$species maps to unknown config '$key'")
            }
    }

    @Test
    fun `mapped configs carry breeding parameters for breeding species`() {
        val goat = DefaultSpeciesConfigs.ALL_DEFAULTS.single {
            it.speciesKey == DefaultSpeciesConfigs.configKeyFor(Species.GOAT_MEAT)
        }
        assertEquals(150, goat.gestationDays)

        val pig = DefaultSpeciesConfigs.ALL_DEFAULTS.single {
            it.speciesKey == DefaultSpeciesConfigs.configKeyFor(Species.PIG)
        }
        assertEquals(114, pig.gestationDays)
    }

    @Test
    fun `llamas and alpacas share one config`() {
        assertEquals("llamas_alpacas", DefaultSpeciesConfigs.configKeyFor(Species.LLAMA))
        assertEquals("llamas_alpacas", DefaultSpeciesConfigs.configKeyFor(Species.ALPACA))
    }

    @Test
    fun `species without a default config map to null`() {
        assertNull(DefaultSpeciesConfigs.configKeyFor(Species.DONKEY))
        assertNull(DefaultSpeciesConfigs.configKeyFor(Species.CUSTOM))
    }
}
