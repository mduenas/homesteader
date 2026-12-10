package com.markduenas.homesteader.domain.service

import com.markduenas.homesteader.TestData
import com.markduenas.homesteader.data.repository.AnimalRepository
import com.markduenas.homesteader.data.repository.TestDatabaseHelper
import com.markduenas.homesteader.domain.model.AnimalStatus
import com.markduenas.homesteader.domain.model.Sex
import com.markduenas.homesteader.domain.model.Species
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for CsvImportService parsing and import against an in-memory SQLite database.
 */
class CsvImportServiceTest {

    private lateinit var animalRepository: AnimalRepository
    private lateinit var service: CsvImportService

    @Before
    fun setup() {
        val database = TestDatabaseHelper.createInMemoryDatabase()
        animalRepository = AnimalRepository(database.animalQueries)
        service = CsvImportService(animalRepository)
    }

    private fun parseSuccess(csv: String): CsvParseResult.Success =
        assertIs<CsvParseResult.Success>(service.parseCsv(csv))

    // region Parsing

    @Test
    fun `parses all supported columns`() {
        val result = parseSuccess(
            """
            name,tag_id,species,breed,sex,birth_date,status,notes
            Bessie,001,cattle_beef,Angus,female,2022-03-15,sold,Good mother
            """.trimIndent()
        )

        val animal = result.animals.single()
        assertEquals("Bessie", animal.name)
        assertEquals("001", animal.tagId)
        assertEquals(Species.CATTLE_BEEF, animal.species)
        assertEquals("Angus", animal.breed)
        assertEquals(Sex.FEMALE, animal.sex)
        assertEquals(LocalDate(2022, 3, 15), animal.birthDate)
        assertEquals(AnimalStatus.SOLD, animal.status)
        assertEquals("Good mother", animal.notes)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun `the generated template parses without errors`() {
        val result = parseSuccess(service.generateCsvTemplate())

        assertEquals(listOf("Bessie", "Max"), result.animals.map { it.name })
        assertEquals(listOf(Species.CATTLE_BEEF, Species.GOAT_DAIRY), result.animals.map { it.species })
        assertNull(result.animals[1].notes)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun `header names are case and space insensitive and column order is free`() {
        val result = parseSuccess(
            """
            Sex,Birth Date,Species,TagId
            M,2023-01-02,Dairy Goat,G-7
            """.trimIndent()
        )

        val animal = result.animals.single()
        assertEquals(Sex.MALE, animal.sex)
        assertEquals(LocalDate(2023, 1, 2), animal.birthDate)
        assertEquals(Species.GOAT_DAIRY, animal.species)
        assertEquals("G-7", animal.tagId)
        assertNull(animal.name)
    }

    @Test
    fun `quoted values may contain commas`() {
        val result = parseSuccess(
            """
            name,species,sex,notes
            "Daisy, Jr.",cattle_dairy,female,"Calm, good milker"
            """.trimIndent()
        )

        val animal = result.animals.single()
        assertEquals("Daisy, Jr.", animal.name)
        assertEquals("Calm, good milker", animal.notes)
    }

    @Test
    fun `species is matched by key, display name or partial name`() {
        val result = parseSuccess(
            """
            species,sex
            PIG,f
            Layer Chicken,hen
            alpaca,u
            """.trimIndent()
        )

        assertEquals(listOf(Species.PIG, Species.CHICKEN_LAYER, Species.ALPACA), result.animals.map { it.species })
    }

    @Test
    fun `common livestock sex terms are recognised`() {
        val result = parseSuccess(
            """
            species,sex
            cattle_beef,bull
            sheep,ewe
            pig,boar
            goat_meat,doe
            duck,drake
            horse,
            """.trimIndent()
        )

        assertEquals(
            listOf(Sex.MALE, Sex.FEMALE, Sex.MALE, Sex.FEMALE, Sex.MALE, Sex.UNKNOWN),
            result.animals.map { it.sex }
        )
    }

    @Test
    fun `status abbreviations are recognised and unknown status defaults to active`() {
        val result = parseSuccess(
            """
            species,sex,status
            sheep,f,d
            sheep,f,t
            sheep,f,retired
            sheep,f,
            """.trimIndent()
        )

        assertEquals(
            listOf(AnimalStatus.DECEASED, AnimalStatus.TRANSFERRED, AnimalStatus.ACTIVE, AnimalStatus.ACTIVE),
            result.animals.map { it.status }
        )
    }

    @Test
    fun `invalid rows are reported with their row number and valid rows are kept`() {
        val result = parseSuccess(
            """
            name,species,sex
            Good,sheep,f
            BadSpecies,dragon,f
            BadSex,sheep,x
            """.trimIndent()
        )

        assertEquals(listOf("Good"), result.animals.map { it.name })
        assertEquals(
            listOf("Row 3: Invalid species 'dragon'", "Row 4: Invalid sex 'x'"),
            result.errors
        )
    }

    @Test
    fun `row with an empty species is rejected instead of defaulting to the first species`() {
        val result = parseSuccess(
            """
            name,species,sex
            Good,sheep,f
            NoSpecies,,f
            """.trimIndent()
        )

        assertEquals(listOf("Good"), result.animals.map { it.name })
        assertEquals(listOf("Row 3: Invalid species ''"), result.errors)
    }

    @Test
    fun `invalid birth date is reported but the animal is still imported without it`() {
        val result = parseSuccess(
            """
            name,species,sex,birth_date
            Undated,sheep,f,03/15/2022
            """.trimIndent()
        )

        assertNull(result.animals.single().birthDate)
        assertEquals(listOf("Row 2: Invalid date format '03/15/2022' (expected YYYY-MM-DD)"), result.errors)
    }

    @Test
    fun `empty content is an error`() {
        val result = service.parseCsv("  \n\n")

        assertEquals(CsvParseResult.Error("CSV is empty"), result)
    }

    @Test
    fun `missing species or sex column is an error`() {
        assertEquals(
            CsvParseResult.Error("Missing required 'species' column"),
            service.parseCsv("name,sex\nBessie,f")
        )
        assertEquals(
            CsvParseResult.Error("Missing required 'sex' column"),
            service.parseCsv("name,species\nBessie,sheep")
        )
    }

    @Test
    fun `all rows invalid is an error listing each problem`() {
        val result = service.parseCsv("species,sex\ndragon,f\nsheep,x")

        val error = assertIs<CsvParseResult.Error>(result)
        assertTrue(error.message.startsWith("No valid animals found."))
        assertTrue(error.message.contains("Row 2: Invalid species 'dragon'"))
        assertTrue(error.message.contains("Row 3: Invalid sex 'x'"))
    }

    @Test
    fun `header only file parses to no animals and no errors`() {
        val result = parseSuccess("species,sex")

        assertTrue(result.animals.isEmpty())
        assertTrue(result.errors.isEmpty())
    }

    // endregion

    // region Import

    @Test
    fun `importAnimals stores every animal and counts them`() = runTest {
        val animals = listOf(
            TestData.createAnimal(id = "", name = "One"),
            TestData.createAnimal(id = "", name = "Two")
        )

        val result = service.importAnimals(animals)

        assertEquals(2, result.importedCount)
        assertTrue(result.errors.isEmpty())
        assertEquals(setOf("One", "Two"), animalRepository.getAllAnimals().first().map { it.name }.toSet())
    }

    @Test
    fun `importAnimals reports failures and keeps importing the rest`() = runTest {
        val animals = listOf(
            TestData.createAnimal(id = "dup", name = "First"),
            TestData.createAnimal(id = "dup", name = "Duplicate id"),
            TestData.createAnimal(id = "other", name = "Third")
        )

        val result = service.importAnimals(animals)

        assertEquals(2, result.importedCount)
        assertEquals(1, result.errors.size)
        assertTrue(result.errors.single().startsWith("Animal 2 (Duplicate id):"))
    }

    @Test
    fun `importing nothing imports nothing`() = runTest {
        val result = service.importAnimals(emptyList())

        assertEquals(0, result.importedCount)
        assertTrue(result.errors.isEmpty())
    }

    // endregion
}
