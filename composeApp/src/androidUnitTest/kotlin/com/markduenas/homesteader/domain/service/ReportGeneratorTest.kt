package com.markduenas.homesteader.domain.service

import com.markduenas.homesteader.TestData
import com.markduenas.homesteader.core.util.DateTimeUtil
import com.markduenas.homesteader.data.repository.AnimalRepository
import com.markduenas.homesteader.data.repository.EventRepository
import com.markduenas.homesteader.data.repository.TestDatabaseHelper
import com.markduenas.homesteader.domain.model.Animal
import com.markduenas.homesteader.domain.model.AnimalEvent
import com.markduenas.homesteader.domain.model.AnimalStatus
import com.markduenas.homesteader.domain.model.BreedingEventData
import com.markduenas.homesteader.domain.model.DateRange
import com.markduenas.homesteader.domain.model.EventData
import com.markduenas.homesteader.domain.model.EventType
import com.markduenas.homesteader.domain.model.HarvestEventData
import com.markduenas.homesteader.domain.model.HealthEventData
import com.markduenas.homesteader.domain.model.ProductionEventData
import com.markduenas.homesteader.domain.model.ReportColumn
import com.markduenas.homesteader.domain.model.ReportData
import com.markduenas.homesteader.domain.model.ReportRow
import com.markduenas.homesteader.domain.model.ReportSummary
import com.markduenas.homesteader.domain.model.ReportType
import com.markduenas.homesteader.domain.model.Sex
import com.markduenas.homesteader.domain.model.Species
import com.markduenas.homesteader.domain.model.StatusChangeEventData
import com.markduenas.homesteader.domain.model.SummaryItem
import com.markduenas.homesteader.domain.model.WeightEventData
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for ReportGenerator against real repositories on an in-memory SQLite database.
 */
class ReportGeneratorTest {

    private lateinit var animalRepository: AnimalRepository
    private lateinit var eventRepository: EventRepository
    private lateinit var generator: ReportGenerator

    @Before
    fun setup() {
        val database = TestDatabaseHelper.createInMemoryDatabase()
        animalRepository = AnimalRepository(database.animalQueries)
        eventRepository = EventRepository(database.animalEventQueries)
        generator = ReportGenerator(animalRepository, eventRepository)
    }

    private suspend fun addAnimal(animal: Animal) {
        animalRepository.insertAnimal(animal)
    }

    private suspend fun addEvent(
        id: String,
        animalId: String,
        type: EventType,
        date: LocalDate,
        data: EventData? = null,
        notes: String? = null
    ) {
        eventRepository.insertEvent(
            AnimalEvent(id = id, animalId = animalId, eventType = type, eventDate = date, notes = notes, eventData = data)
        )
    }

    private fun ReportSummary.value(label: String): String? = items.firstOrNull { it.label == label }?.value

    // region Inventory

    @Test
    fun `inventory counts animals by status and species`() = runTest {
        addAnimal(TestData.createAnimal(id = "1", name = "Bessie", species = Species.CATTLE_BEEF))
        addAnimal(TestData.createAnimal(id = "2", name = "Daisy", species = Species.CATTLE_BEEF, status = AnimalStatus.SOLD))
        addAnimal(TestData.createAnimal(id = "3", name = "Billy", species = Species.GOAT_MEAT, status = AnimalStatus.DECEASED))
        addAnimal(TestData.createAnimal(id = "4", name = "Nanny", species = Species.GOAT_MEAT, status = AnimalStatus.TRANSFERRED))

        val report = generator.generateReport(ReportType.ANIMAL_INVENTORY)

        assertEquals("4", report.summary.value("Total Animals"))
        assertEquals("1", report.summary.value("Active"))
        assertEquals("1", report.summary.value("Sold"))
        assertEquals("1", report.summary.value("Deceased"))
        assertEquals("2", report.summary.value("Beef Cattle"))
        assertEquals("2", report.summary.value("Meat Goat"))
        assertEquals(4, report.rows.size)
    }

    @Test
    fun `inventory row shows dashes for missing tag and birth date`() = runTest {
        addAnimal(TestData.createAnimal(id = "1", name = "Nameless Tagless", tagId = null, birthDate = null, sex = Sex.MALE))

        val row = generator.generateReport(ReportType.ANIMAL_INVENTORY).rows.single()

        assertEquals(listOf("Nameless Tagless", "-", "Beef Cattle", "Male", "-", "Active"), row.columns)
    }

    @Test
    fun `inventory of an empty herd reports zero animals`() = runTest {
        val report = generator.generateReport(ReportType.ANIMAL_INVENTORY)

        assertEquals("0", report.summary.value("Total Animals"))
        assertTrue(report.rows.isEmpty())
    }

    // endregion

    // region Breeding and health

    @Test
    fun `breeding summary counts events and sums offspring from births only`() = runTest {
        addAnimal(TestData.createAnimal(id = "cow", name = "Bessie"))
        addEvent("e1", "cow", EventType.BRED, LocalDate(2024, 1, 10), BreedingEventData(sireName = "Duke"))
        addEvent("e2", "cow", EventType.PREGNANCY_CHECK, LocalDate(2024, 2, 20))
        addEvent("e3", "cow", EventType.BIRTH, LocalDate(2024, 10, 20), BreedingEventData(offspringCount = 2))
        addEvent("e4", "cow", EventType.BIRTH, LocalDate(2024, 11, 1), BreedingEventData(offspringCount = 1))
        // Offspring count on a non-birth event must not be added to the total
        addEvent("e5", "cow", EventType.WEANING, LocalDate(2024, 11, 5), BreedingEventData(offspringCount = 9))
        addEvent("e6", "cow", EventType.VACCINATION, LocalDate(2024, 3, 1))

        val report = generator.generateReport(ReportType.BREEDING_SUMMARY)

        assertEquals("5", report.summary.value("Total Breeding Events"))
        assertEquals("1", report.summary.value("Breedings"))
        assertEquals("1", report.summary.value("Pregnancy Checks"))
        assertEquals("2", report.summary.value("Births"))
        assertEquals("3", report.summary.value("Total Offspring"))
        val bredRow = report.rows.single { it.columns[2] == "Bred" }
        assertEquals(listOf("2024-01-10", "Bessie", "Bred", "Duke", "-", "-"), bredRow.columns)
    }

    @Test
    fun `events for animals that no longer exist are labelled Unknown`() = runTest {
        addEvent("e1", "gone", EventType.BRED, LocalDate(2024, 1, 10))

        val report = generator.generateReport(ReportType.BREEDING_SUMMARY)

        assertEquals("Unknown", report.rows.single().columns[1])
    }

    @Test
    fun `health history counts vaccinations treatments and vet visits`() = runTest {
        addAnimal(TestData.createAnimal(id = "cow", name = "Bessie"))
        addEvent("e1", "cow", EventType.VACCINATION, LocalDate(2024, 4, 1), HealthEventData(medicationName = "Covexin 8"))
        addEvent("e2", "cow", EventType.VACCINATION, LocalDate(2024, 5, 1))
        addEvent("e3", "cow", EventType.TREATMENT, LocalDate(2024, 6, 1), HealthEventData(veterinarian = "Dr. Lee"))
        addEvent("e4", "cow", EventType.VET_VISIT, LocalDate(2024, 7, 1), notes = "Annual check")
        addEvent("e5", "cow", EventType.DEWORMING, LocalDate(2024, 8, 1))
        addEvent("e6", "cow", EventType.BRED, LocalDate(2024, 8, 2))

        val report = generator.generateReport(ReportType.HEALTH_HISTORY)

        assertEquals("5", report.summary.value("Total Health Events"))
        assertEquals("2", report.summary.value("Vaccinations"))
        assertEquals("1", report.summary.value("Treatments"))
        assertEquals("1", report.summary.value("Vet Visits"))
        val vaccineRow = report.rows.single { it.columns[0] == "2024-04-01" }
        assertEquals(listOf("2024-04-01", "Bessie", "Vaccination", "Covexin 8", "-", "-"), vaccineRow.columns)
    }

    @Test
    fun `date range limits the events included and is echoed on the report`() = runTest {
        addAnimal(TestData.createAnimal(id = "cow"))
        addEvent("before", "cow", EventType.VACCINATION, LocalDate(2024, 3, 31))
        addEvent("first", "cow", EventType.VACCINATION, LocalDate(2024, 4, 1))
        addEvent("last", "cow", EventType.VACCINATION, LocalDate(2024, 4, 30))
        addEvent("after", "cow", EventType.VACCINATION, LocalDate(2024, 5, 1))
        val range = DateRange(LocalDate(2024, 4, 1), LocalDate(2024, 4, 30))

        val report = generator.generateReport(ReportType.HEALTH_HISTORY, range)

        assertEquals(range, report.dateRange)
        assertEquals(setOf("2024-04-01", "2024-04-30"), report.rows.map { it.columns[0] }.toSet())
    }

    // endregion

    // region Production and weight

    @Test
    fun `production report totals milk and eggs and omits missing products`() = runTest {
        addAnimal(TestData.createAnimal(id = "goat", name = "Nanny", species = Species.GOAT_DAIRY))
        addAnimal(TestData.createAnimal(id = "hen", name = "Clucky", species = Species.CHICKEN_LAYER))
        addEvent("m1", "goat", EventType.MILK_RECORD, LocalDate(2024, 5, 1), ProductionEventData(milkQuantity = 2.5, milkUnit = "gallons"))
        addEvent("m2", "goat", EventType.MILK_RECORD, LocalDate(2024, 5, 2), ProductionEventData(milkQuantity = 3.25, milkUnit = "gallons"))
        addEvent("g1", "hen", EventType.EGG_COLLECTION, LocalDate(2024, 5, 1), ProductionEventData(eggCount = 12))
        addEvent("g2", "hen", EventType.EGG_COLLECTION, LocalDate(2024, 5, 2), ProductionEventData(eggCount = 6))

        val report = generator.generateReport(ReportType.PRODUCTION_REPORT)

        assertEquals("4", report.summary.value("Total Records"))
        // 2.5 + 3.25 = 5.75
        assertEquals("5.75", report.summary.value("Total Milk"))
        assertEquals("18", report.summary.value("Total Eggs"))
        assertNull(report.summary.value("Total Fiber"))
        val milkRow = report.rows.single { it.columns[0] == "2024-05-01" && it.columns[2] == "Milk" }
        assertEquals("2.5 gallons", milkRow.columns[3])
        val eggRow = report.rows.single { it.columns[0] == "2024-05-02" && it.columns[2] == "Eggs" }
        assertEquals("6 eggs", eggRow.columns[3])
    }

    @Test
    fun `production report totals shearing fiber weight`() = runTest {
        addAnimal(TestData.createAnimal(id = "sheep", name = "Woolly", species = Species.SHEEP))
        addEvent("s1", "sheep", EventType.SHEARING, LocalDate(2024, 4, 1), ProductionEventData(fiberWeight = 7.5, fiberUnit = "lbs"))
        addEvent("s2", "sheep", EventType.SHEARING, LocalDate(2025, 4, 1), ProductionEventData(fiberWeight = 8.0, fiberUnit = "lbs"))

        val report = generator.generateReport(ReportType.PRODUCTION_REPORT)

        // 7.5 + 8.0 = 15.5
        assertEquals("15.50", report.summary.value("Total Fiber"))
        assertNull(report.summary.value("Total Milk"))
        assertNull(report.summary.value("Total Eggs"))
    }

    @Test
    fun `weight report averages recorded weights`() = runTest {
        addAnimal(TestData.createAnimal(id = "steer", name = "Big Red"))
        addEvent("w1", "steer", EventType.WEIGHT_RECORD, LocalDate(2024, 1, 1), WeightEventData(weight = 500.0))
        addEvent("w2", "steer", EventType.WEIGHT_RECORD, LocalDate(2024, 4, 1), WeightEventData(weight = 650.0, condition = "6"))

        val report = generator.generateReport(ReportType.WEIGHT_TRACKING)

        assertEquals("2", report.summary.value("Total Records"))
        // (500 + 650) / 2 = 575.0
        assertEquals("575.0 lbs", report.summary.value("Average Weight"))
        val aprilRow = report.rows.single { it.columns[0] == "2024-04-01" }
        assertEquals(listOf("2024-04-01", "Big Red", "650.0 lbs", "6", "-"), aprilRow.columns)
    }

    @Test
    fun `weight report without records shows a dash for the average`() = runTest {
        val report = generator.generateReport(ReportType.WEIGHT_TRACKING)

        assertEquals("0", report.summary.value("Total Records"))
        assertEquals("-", report.summary.value("Average Weight"))
    }

    // endregion

    // region Event timeline

    @Test
    fun `timeline lists events newest first with category counts`() = runTest {
        addAnimal(TestData.createAnimal(id = "cow", name = "Bessie"))
        addEvent("e1", "cow", EventType.VACCINATION, LocalDate(2024, 1, 1), notes = "Spring shots")
        addEvent("e2", "cow", EventType.BRED, LocalDate(2024, 3, 1))
        addEvent("e3", "cow", EventType.TREATMENT, LocalDate(2024, 2, 1))

        val report = generator.generateReport(ReportType.EVENT_TIMELINE)

        assertEquals(listOf("2024-03-01", "2024-02-01", "2024-01-01"), report.rows.map { it.columns[0] })
        assertEquals(listOf("2024-01-01", "Bessie", "Health: Vaccination", "Spring shots"), report.rows.last().columns)
        assertEquals("-", report.rows.first().columns[3])
        assertEquals("3", report.summary.value("Total Events"))
        assertEquals("2", report.summary.value("Health"))
        assertEquals("1", report.summary.value("Breeding"))
    }

    // endregion

    // region Sales and revenue

    @Test
    fun `sales report computes harvest processing cost net revenue and price per pound`() = runTest {
        addAnimal(TestData.createAnimal(id = "steer", name = "Big Red", birthDate = LocalDate(2022, 1, 15), sex = Sex.MALE))
        addEvent(
            "h1", "steer", EventType.HARVEST, LocalDate(2024, 3, 20),
            HarvestEventData(
                liveWeight = 1100.0,
                dressedWeight = 660.0,
                purpose = "Sale",
                revenue = 3300.0,
                buyer = "Freezer beef customer",
                killFee = 125.0,
                butcherPricePerPound = 0.95
            )
        )

        val report = generator.generateReport(ReportType.SALES_REVENUE)

        // processing = kill fee + per-lb fee x dressed weight = 125.00 + 0.95 x 660 = 125.00 + 627.00 = 752.00
        // net = 3300.00 - 752.00 = 2548.00
        // price per lb = 3300.00 / 660 = 5.00
        // age: 2022-01-15 -> 2024-03-20 = 730 + 65 = 795 days -> 2 yr, 65 / 30 = 2 mo
        val row = report.rows.single()
        assertEquals(
            listOf(
                "Mar 20, 2024", "Big Red", "Beef Cattle", "2 yr 2 mo", "Harvest (Sale)",
                "1100.0 lbs", "660.0 lbs", "$3300.00", "$752.00", "$2548.00", "$5.00", "Freezer beef customer"
            ),
            row.columns
        )
        assertEquals("$3300.00", report.summary.value("Gross Revenue"))
        assertEquals("$752.00", report.summary.value("Processing Costs"))
        assertEquals("$2548.00", report.summary.value("Net Revenue"))
        assertEquals("0", report.summary.value("Animals Sold"))
        assertEquals("1", report.summary.value("Animals Harvested"))
    }

    @Test
    fun `sales report combines sales and harvests in its totals`() = runTest {
        addAnimal(TestData.createAnimal(id = "heifer", name = "Rosie"))
        addAnimal(TestData.createAnimal(id = "steer", name = "Big Red"))
        addEvent(
            "s1", "heifer", EventType.STATUS_CHANGE, LocalDate(2024, 6, 1),
            StatusChangeEventData(previousStatus = "ACTIVE", newStatus = "SOLD", salePrice = 1850.0, saleWeight = 1200.0, buyer = "Neighbor")
        )
        addEvent(
            "h1", "steer", EventType.HARVEST, LocalDate(2024, 5, 1),
            HarvestEventData(dressedWeight = 600.0, revenue = 2700.0, killFee = 100.0, butcherPricePerPound = 1.10)
        )

        val report = generator.generateReport(ReportType.SALES_REVENUE)

        // sale: gross 1850.00, no processing, net 1850.00
        // harvest: processing 100.00 + 1.10 x 600 = 760.00, net 2700.00 - 760.00 = 1940.00
        // totals: gross 1850 + 2700 = 4550.00, processing 760.00, net 1850 + 1940 = 3790.00
        assertEquals("$4550.00", report.summary.value("Gross Revenue"))
        assertEquals("$760.00", report.summary.value("Processing Costs"))
        assertEquals("$3790.00", report.summary.value("Net Revenue"))
        assertEquals("1", report.summary.value("Animals Sold"))
        assertEquals("1", report.summary.value("Animals Harvested"))
        assertEquals("2", report.summary.value("Total Records"))

        // Newest first
        val saleRow = report.rows.first()
        assertEquals("Sold", saleRow.columns[4])
        assertEquals("1200.0 lbs", saleRow.columns[5])
        assertEquals("$1850.00", saleRow.columns[7])
        assertEquals("-", saleRow.columns[8])
        assertEquals("$1850.00", saleRow.columns[9])
        assertEquals("Neighbor", saleRow.columns[11])
    }

    @Test
    fun `personal use harvest without revenue has no net revenue or price per pound`() = runTest {
        addAnimal(TestData.createAnimal(id = "pig", name = "Hamlet", species = Species.PIG, birthDate = null))
        addEvent(
            "h1", "pig", EventType.HARVEST, LocalDate(2024, 11, 1),
            HarvestEventData(liveWeight = 280.0, dressedWeight = 200.0, killFee = 75.0)
        )

        val report = generator.generateReport(ReportType.SALES_REVENUE)

        val row = report.rows.single()
        assertEquals("-", row.columns[3]) // age unknown without birth date
        assertEquals("Harvest (Personal Use)", row.columns[4])
        assertEquals("-", row.columns[7])
        assertEquals("$75.00", row.columns[8])
        assertEquals("-", row.columns[9])
        assertEquals("-", row.columns[10])
        assertEquals("$0.00", report.summary.value("Gross Revenue"))
        assertEquals("$75.00", report.summary.value("Processing Costs"))
        assertEquals("$0.00", report.summary.value("Net Revenue"))
    }

    @Test
    fun `harvest with zero dressed weight does not divide by zero`() = runTest {
        addAnimal(TestData.createAnimal(id = "steer"))
        addEvent("h1", "steer", EventType.HARVEST, LocalDate(2024, 5, 1), HarvestEventData(dressedWeight = 0.0, revenue = 500.0))

        val row = generator.generateReport(ReportType.SALES_REVENUE).rows.single()

        assertEquals("$500.00", row.columns[7])
        assertEquals("-", row.columns[8])
        assertEquals("$500.00", row.columns[9])
        assertEquals("-", row.columns[10])
    }

    @Test
    fun `sales report age is shown in days and months for young animals`() = runTest {
        addAnimal(TestData.createAnimal(id = "calf", birthDate = LocalDate(2024, 1, 1)))
        addAnimal(TestData.createAnimal(id = "kid", species = Species.GOAT_MEAT, birthDate = LocalDate(2024, 1, 1)))
        addEvent("s1", "calf", EventType.STATUS_CHANGE, LocalDate(2024, 1, 21), StatusChangeEventData(newStatus = "SOLD", salePrice = 400.0))
        addEvent("s2", "kid", EventType.STATUS_CHANGE, LocalDate(2024, 4, 30), StatusChangeEventData(newStatus = "SOLD", salePrice = 250.0))

        val rows = generator.generateReport(ReportType.SALES_REVENUE).rows

        // kid: Jan 1 -> Apr 30 2024 = 120 days -> 120 / 30 = 4 mo
        assertEquals("4 mo", rows[0].columns[3])
        // calf: Jan 1 -> Jan 21 = 20 days
        assertEquals("20 days", rows[1].columns[3])
    }

    @Test
    fun `sales report respects the date range and skips events for missing animals`() = runTest {
        addAnimal(TestData.createAnimal(id = "cow"))
        addEvent("in", "cow", EventType.STATUS_CHANGE, LocalDate(2024, 6, 15), StatusChangeEventData(newStatus = "SOLD", salePrice = 1000.0))
        addEvent("out", "cow", EventType.STATUS_CHANGE, LocalDate(2023, 6, 15), StatusChangeEventData(newStatus = "SOLD", salePrice = 900.0))
        addEvent("orphan", "deleted", EventType.HARVEST, LocalDate(2024, 6, 20), HarvestEventData(revenue = 800.0))

        val report = generator.generateReport(
            ReportType.SALES_REVENUE,
            DateRange(LocalDate(2024, 1, 1), LocalDate(2024, 12, 31))
        )

        assertEquals(1, report.rows.size)
        assertEquals("$1000.00", report.summary.value("Gross Revenue"))
    }

    // endregion

    // region Steer harvest availability

    @Test
    fun `steer harvest report buckets active male cattle by time to target age`() = runTest {
        val today = DateTimeUtil.today()
        // Two-year target = 730 days of age
        fun bornDaysAgo(days: Int) = today.minus(DatePeriod(days = days))
        addAnimal(TestData.createAnimal(id = "ready", name = "Ready", sex = Sex.MALE, birthDate = bornDaysAgo(800)))
        addAnimal(TestData.createAnimal(id = "soon", name = "Soon", sex = Sex.MALE, species = Species.CATTLE_DAIRY, birthDate = bornDaysAgo(700)))
        addAnimal(TestData.createAnimal(id = "later", name = "Later", sex = Sex.MALE, birthDate = bornDaysAgo(600)))
        addAnimal(TestData.createAnimal(id = "young", name = "Young", sex = Sex.MALE, birthDate = bornDaysAgo(100)))
        addAnimal(TestData.createAnimal(id = "unknown", name = "Unknown Age", sex = Sex.MALE, birthDate = null))
        // Excluded: heifer, sold steer, male goat
        addAnimal(TestData.createAnimal(id = "heifer", sex = Sex.FEMALE, birthDate = bornDaysAgo(800)))
        addAnimal(TestData.createAnimal(id = "sold", sex = Sex.MALE, status = AnimalStatus.SOLD, birthDate = bornDaysAgo(800)))
        addAnimal(TestData.createAnimal(id = "buck", sex = Sex.MALE, species = Species.GOAT_MEAT, birthDate = bornDaysAgo(800)))

        val report = generator.generateReport(ReportType.STEER_HARVEST_AVAILABILITY, harvestAgeYears = 2)

        assertEquals("Steer Harvest Availability (2-Year Target)", report.title)
        assertEquals("5", report.summary.value("Total Active Male Cattle"))
        assertEquals("1", report.summary.value("Ready Now"))
        assertEquals("1", report.summary.value("Within 90 Days"))
        assertEquals("1", report.summary.value("Within 180 Days"))
        assertEquals("1", report.summary.value("No Birth Date"))

        // Sorted by harvest date, animals without a birth date last
        assertEquals(listOf("Ready", "Soon", "Later", "Young", "Unknown Age"), report.rows.map { it.columns[0] })
        assertEquals(
            listOf("Ready Now", "Within 90 days", "Within 180 days", "> 6 months", "No birth date"),
            report.rows.map { it.columns[6] }
        )
        val soonRow = report.rows[1]
        assertEquals(today.plus(DatePeriod(days = 30)).toString(), soonRow.columns[5])
    }

    @Test
    fun `steer reaching target age today is ready and 90 and 91 days out fall in different buckets`() = runTest {
        val today = DateTimeUtil.today()
        addAnimal(TestData.createAnimal(id = "today", name = "Today", sex = Sex.MALE, birthDate = today.minus(DatePeriod(days = 365))))
        addAnimal(TestData.createAnimal(id = "d90", name = "Ninety", sex = Sex.MALE, birthDate = today.minus(DatePeriod(days = 275))))
        addAnimal(TestData.createAnimal(id = "d91", name = "NinetyOne", sex = Sex.MALE, birthDate = today.minus(DatePeriod(days = 274))))

        val report = generator.generateReport(ReportType.STEER_HARVEST_AVAILABILITY, harvestAgeYears = 1)

        val statusByName = report.rows.associate { it.columns[0] to it.columns[6] }
        assertEquals("Ready Now", statusByName["Today"])
        assertEquals("Within 90 days", statusByName["Ninety"])
        assertEquals("Within 180 days", statusByName["NinetyOne"])
        // 365 days old at a 1-year target -> 1.0 years
        assertEquals("1.0 yrs", report.rows.first().columns[4])
        assertFalse(report.summary.items.any { it.label == "No Birth Date" })
    }

    // endregion

    // region Columns and export

    @Test
    fun `every report row has one value per column header`() = runTest {
        val today = DateTimeUtil.today()
        addAnimal(TestData.createAnimal(id = "cow", name = "Bessie", sex = Sex.MALE, birthDate = today.minus(DatePeriod(days = 400))))
        val date = LocalDate(2024, 6, 1)
        addEvent("e1", "cow", EventType.BRED, date, BreedingEventData(sireName = "Duke"))
        addEvent("e2", "cow", EventType.VACCINATION, date, HealthEventData(medicationName = "X"))
        addEvent("e3", "cow", EventType.MILK_RECORD, date, ProductionEventData(milkQuantity = 1.0))
        addEvent("e4", "cow", EventType.WEIGHT_RECORD, date, WeightEventData(weight = 900.0))
        addEvent("e5", "cow", EventType.STATUS_CHANGE, date, StatusChangeEventData(newStatus = "SOLD", salePrice = 10.0))
        addEvent("e6", "cow", EventType.HARVEST, date, HarvestEventData(revenue = 10.0))

        ReportType.entries.forEach { type ->
            val report = generator.generateReport(type)
            val columnCount = generator.getColumnsForReportType(type).size
            assertTrue(report.rows.isNotEmpty(), "$type should have rows for this data")
            report.rows.forEach { row ->
                assertEquals(columnCount, row.columns.size, "$type row width")
            }
        }
    }

    private fun sampleReport() = ReportData(
        reportType = ReportType.ANIMAL_INVENTORY,
        title = "Animal Inventory Report",
        generatedAt = "2024-06-01T12:00:00Z",
        dateRange = DateRange(LocalDate(2024, 1, 1), LocalDate(2024, 6, 1)),
        summary = ReportSummary(listOf(SummaryItem("Total Animals", "2"))),
        rows = listOf(
            ReportRow(listOf("Bessie \"Boss\"", "A,1")),
            ReportRow(listOf("An extremely long animal name", "B2"))
        )
    )

    @Test
    fun `csv export quotes every cell and escapes embedded quotes`() {
        val columns = listOf(
            ReportColumn("Name"),
            ReportColumn("Tag #")
        )

        val csv = generator.exportToCsv(sampleReport(), columns)

        val lines = csv.trimEnd().lines()
        assertEquals("\"Name\",\"Tag #\"", lines[0])
        assertEquals("\"Bessie \"\"Boss\"\"\",\"A,1\"", lines[1])
        assertEquals("\"An extremely long animal name\",\"B2\"", lines[2])
        assertEquals(3, lines.size)
    }

    @Test
    fun `text export includes title range summary and truncated cells`() {
        val columns = listOf(
            ReportColumn("Name"),
            ReportColumn("Tag #")
        )

        val text = generator.exportToText(sampleReport(), columns)

        assertTrue(text.contains("Animal Inventory Report"))
        assertTrue(text.contains("Date Range: 2024-01-01 to 2024-06-01"))
        assertTrue(text.contains("Total Animals: 2"))
        // Cells are cut to 15 characters
        assertTrue(text.contains("An extremely lo | B2"))
        assertFalse(text.contains("An extremely long"))
    }

    @Test
    fun `text export omits the date range line when there is none`() {
        val columns = listOf(ReportColumn("Name"))

        val text = generator.exportToText(sampleReport().copy(dateRange = null), columns)

        assertFalse(text.contains("Date Range"))
    }

    // endregion
}
