package com.markduenas.homesteader.domain.service

import com.markduenas.homesteader.TestData
import com.markduenas.homesteader.core.util.DateTimeUtil
import com.markduenas.homesteader.data.repository.ReminderRepository
import com.markduenas.homesteader.data.repository.SpeciesConfigRepository
import com.markduenas.homesteader.data.repository.TestDatabaseHelper
import com.markduenas.homesteader.domain.model.BreedingEventData
import com.markduenas.homesteader.domain.model.DefaultSpeciesConfigs
import com.markduenas.homesteader.domain.model.EventType
import com.markduenas.homesteader.domain.model.HealthEventData
import com.markduenas.homesteader.domain.model.ReminderType
import com.markduenas.homesteader.domain.model.Species
import com.markduenas.homesteader.fakes.FakeNotificationService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Tests for ReminderService against real repositories on an in-memory SQLite database.
 */
class ReminderServiceTest {

    private lateinit var reminderRepository: ReminderRepository
    private lateinit var speciesConfigRepository: SpeciesConfigRepository
    private lateinit var notificationService: FakeNotificationService
    private lateinit var service: ReminderService

    private val breedingDate = LocalDate(2024, 3, 1)

    @Before
    fun setup() {
        val database = TestDatabaseHelper.createInMemoryDatabase()
        reminderRepository = ReminderRepository(database.reminderQueries)
        speciesConfigRepository = SpeciesConfigRepository(database.speciesConfigQueries)
        notificationService = FakeNotificationService()
        service = ReminderService(reminderRepository, speciesConfigRepository, notificationService)
    }

    private suspend fun allReminders() = reminderRepository.getAllReminders().first()

    // region Breeding

    @Test
    fun `bred event creates pregnancy check and birth due reminders from species gestation`() = runTest {
        speciesConfigRepository.insertConfig(TestData.createSpeciesConfig(gestationDays = 283))
        val event = TestData.createEvent(id = "bred-1", eventType = EventType.BRED, eventDate = breedingDate)

        service.generateBreedingReminders(event, "Bessie", "cattle_beef")

        val reminders = allReminders().associateBy { it.reminderType }
        assertEquals(2, reminders.size)

        // Mar 1 + 35 days: 30 days to Mar 31, 5 more -> Apr 5
        val pregnancyCheck = assertNotNull(reminders[ReminderType.PREGNANCY_CHECK])
        assertEquals(LocalDate(2024, 4, 5), pregnancyCheck.dueDate)
        assertEquals("bred-1", pregnancyCheck.sourceEventId)
        assertEquals("test-animal-1", pregnancyCheck.animalId)
        assertTrue(pregnancyCheck.description!!.contains("Bessie"))

        // Mar 1 + 283 days: to Nov 30 is 274 days, 9 more -> Dec 9
        val birthDue = assertNotNull(reminders[ReminderType.BIRTH_DUE])
        assertEquals(LocalDate(2024, 12, 9), birthDue.dueDate)
        assertEquals("Gestation: 283 days", birthDue.customData?.notes)
    }

    @Test
    fun `bred event carries sire details into reminder data`() = runTest {
        speciesConfigRepository.insertConfig(TestData.createSpeciesConfig())
        val event = TestData.createEvent(eventType = EventType.BRED, eventDate = breedingDate).copy(
            eventData = BreedingEventData(sireId = "bull-7", sireName = "Duke")
        )

        service.generateBreedingReminders(event, "Bessie", "cattle_beef")

        allReminders().forEach { reminder ->
            assertEquals("bull-7", reminder.customData?.sireId)
            assertEquals("Duke", reminder.customData?.sireName)
        }
    }

    @Test
    fun `bred event without gestation period only creates pregnancy check`() = runTest {
        speciesConfigRepository.insertConfig(TestData.createSpeciesConfig(gestationDays = null))
        val event = TestData.createEvent(eventType = EventType.BRED, eventDate = breedingDate)

        service.generateBreedingReminders(event, "Bessie", "cattle_beef")

        val reminders = allReminders()
        assertEquals(listOf(ReminderType.PREGNANCY_CHECK), reminders.map { it.reminderType })
    }

    @Test
    fun `zero gestation days is treated as unknown`() = runTest {
        speciesConfigRepository.insertConfig(TestData.createSpeciesConfig(gestationDays = 0))
        val event = TestData.createEvent(eventType = EventType.BRED, eventDate = breedingDate)

        service.generateBreedingReminders(event, "Bessie", "cattle_beef")

        assertEquals(listOf(ReminderType.PREGNANCY_CHECK), allReminders().map { it.reminderType })
    }

    @Test
    fun `bred goat gets reminders from the seeded default config`() = runTest {
        speciesConfigRepository.initializeDefaultConfigs()
        val event = TestData.createEvent(eventType = EventType.BRED, eventDate = breedingDate)
        val goatKey = DefaultSpeciesConfigs.configKeyFor(Species.GOAT_MEAT)!!

        service.generateBreedingReminders(event, "Nanny", goatKey)

        // Mar 1 + 150 days: to Jul 31 is 152 days, so 2 days earlier -> Jul 29
        val birthDue = allReminders().single { it.reminderType == ReminderType.BIRTH_DUE }
        assertEquals(LocalDate(2024, 7, 29), birthDue.dueDate)
    }

    @Test
    fun `bred chicken gets no pregnancy check because its config does not track pregnancy`() = runTest {
        speciesConfigRepository.initializeDefaultConfigs()
        val event = TestData.createEvent(eventType = EventType.BRED, eventDate = breedingDate)
        val chickenKey = DefaultSpeciesConfigs.configKeyFor(Species.CHICKEN_LAYER)!!

        service.generateBreedingReminders(event, "Henrietta", chickenKey)

        assertTrue(allReminders().isEmpty())
    }

    @Test
    fun `species not tracking pregnancy still gets birth due reminder from gestation`() = runTest {
        speciesConfigRepository.insertConfig(TestData.createSpeciesConfig(trackPregnancy = false, gestationDays = 283))
        val event = TestData.createEvent(eventType = EventType.BRED, eventDate = breedingDate)

        service.generateBreedingReminders(event, "Bessie", "cattle_beef")

        assertEquals(listOf(ReminderType.BIRTH_DUE), allReminders().map { it.reminderType })
    }

    @Test
    fun `breeding reminders are not created for other event types`() = runTest {
        speciesConfigRepository.insertConfig(TestData.createSpeciesConfig())
        val event = TestData.createEvent(eventType = EventType.VACCINATION, eventDate = breedingDate)

        service.generateBreedingReminders(event, "Bessie", "cattle_beef")

        assertTrue(allReminders().isEmpty())
    }

    @Test
    fun `breeding reminders are not created when species config is missing`() = runTest {
        val event = TestData.createEvent(eventType = EventType.BRED, eventDate = breedingDate)

        service.generateBreedingReminders(event, "Bessie", "no_such_species")

        assertTrue(allReminders().isEmpty())
    }

    @Test
    fun `regenerating for the same event replaces earlier reminders`() = runTest {
        speciesConfigRepository.insertConfig(TestData.createSpeciesConfig())
        val event = TestData.createEvent(id = "bred-1", eventType = EventType.BRED, eventDate = breedingDate)

        service.generateBreedingReminders(event, "Bessie", "cattle_beef")
        service.generateBreedingReminders(event.copy(eventDate = LocalDate(2024, 3, 10)), "Bessie", "cattle_beef")

        val reminders = allReminders()
        assertEquals(2, reminders.size)
        val pregnancyCheck = reminders.single { it.reminderType == ReminderType.PREGNANCY_CHECK }
        assertEquals(LocalDate(2024, 4, 14), pregnancyCheck.dueDate)
    }

    // endregion

    // region Birth and heat

    @Test
    fun `birth event creates weaning reminder from species weaning age`() = runTest {
        speciesConfigRepository.insertConfig(TestData.createSpeciesConfig(weaningAgeDays = 60))
        val event = TestData.createEvent(eventType = EventType.BIRTH, eventDate = LocalDate(2024, 1, 15))

        service.generateBirthReminders(event, "Bessie", "cattle_beef")

        val weaning = allReminders().single()
        assertEquals(ReminderType.WEANING_DUE, weaning.reminderType)
        // Jan 15 + 60 days: 16 days to Jan 31, 29 to Feb 29 (leap year), 15 more -> Mar 15
        assertEquals(LocalDate(2024, 3, 15), weaning.dueDate)
    }

    @Test
    fun `birth event without weaning age creates no reminder`() = runTest {
        speciesConfigRepository.insertConfig(TestData.createSpeciesConfig(weaningAgeDays = null))
        val event = TestData.createEvent(eventType = EventType.BIRTH, eventDate = LocalDate(2024, 1, 15))

        service.generateBirthReminders(event, "Bessie", "cattle_beef")

        assertTrue(allReminders().isEmpty())
    }

    @Test
    fun `birth reminders are not created for a bred event`() = runTest {
        speciesConfigRepository.insertConfig(TestData.createSpeciesConfig())
        val event = TestData.createEvent(eventType = EventType.BRED, eventDate = LocalDate(2024, 1, 15))

        service.generateBirthReminders(event, "Bessie", "cattle_beef")

        assertTrue(allReminders().isEmpty())
    }

    @Test
    fun `heat event creates next heat reminder one cycle later`() = runTest {
        speciesConfigRepository.insertConfig(TestData.createSpeciesConfig(heatCycleDays = 21))
        val event = TestData.createEvent(eventType = EventType.HEAT_OBSERVED, eventDate = LocalDate(2024, 12, 20))

        service.generateHeatReminders(event, "Bessie", "cattle_beef")

        val heat = allReminders().single()
        assertEquals(ReminderType.HEAT_EXPECTED, heat.reminderType)
        // Dec 20 + 21 days crosses the year: 11 days to Dec 31, 10 more -> Jan 10
        assertEquals(LocalDate(2025, 1, 10), heat.dueDate)
    }

    @Test
    fun `heat event without cycle length creates no reminder`() = runTest {
        speciesConfigRepository.insertConfig(TestData.createSpeciesConfig(heatCycleDays = null))
        val event = TestData.createEvent(eventType = EventType.HEAT_OBSERVED, eventDate = LocalDate(2024, 12, 20))

        service.generateHeatReminders(event, "Bessie", "cattle_beef")

        assertTrue(allReminders().isEmpty())
    }

    // endregion

    // region Vaccination

    @Test
    fun `vaccination with interval creates recurring reminder naming the vaccine`() = runTest {
        val event = TestData.createEvent(
            id = "vacc-1",
            eventType = EventType.VACCINATION,
            eventDate = LocalDate(2024, 5, 1)
        ).copy(eventData = HealthEventData(medicationName = "Covexin 8"))

        service.generateVaccinationReminders(event, "Bessie", nextDueInDays = 365)

        val reminder = allReminders().single()
        assertEquals(ReminderType.VACCINATION_DUE, reminder.reminderType)
        // 2024-05-01 + 365 days = 2025-05-01 (no Feb 29 in between)
        assertEquals(LocalDate(2025, 5, 1), reminder.dueDate)
        assertTrue(reminder.isRecurring)
        assertEquals(365, reminder.recurrenceIntervalDays)
        assertEquals("Revaccinate Bessie with Covexin 8", reminder.description)
        assertEquals("Covexin 8", reminder.customData?.vaccineName)
        assertEquals("vacc-1", reminder.sourceEventId)
    }

    @Test
    fun `vaccination without vaccine name uses generic description`() = runTest {
        val event = TestData.createEvent(eventType = EventType.VACCINATION, eventDate = LocalDate(2024, 5, 1))

        service.generateVaccinationReminders(event, "Bessie", nextDueInDays = 30)

        assertEquals("Revaccination due for Bessie", allReminders().single().description)
    }

    @Test
    fun `vaccination without interval creates no reminder`() = runTest {
        val event = TestData.createEvent(eventType = EventType.VACCINATION, eventDate = LocalDate(2024, 5, 1))

        service.generateVaccinationReminders(event, "Bessie", nextDueInDays = null)

        assertTrue(allReminders().isEmpty())
    }

    // endregion

    // region Completion and cleanup

    @Test
    fun `completing a one-off reminder marks it done without a follow-up`() = runTest {
        val id = service.createCustomReminder(
            animalId = "a-1",
            title = "Fix fence",
            description = null,
            dueDate = LocalDate(2024, 6, 1)
        )
        val reminder = reminderRepository.getReminderById(id).first()!!

        service.completeReminder(reminder)

        val reminders = allReminders()
        assertEquals(1, reminders.size)
        assertTrue(reminders.single().isCompleted)
    }

    @Test
    fun `completing a recurring reminder schedules the next occurrence`() = runTest {
        val id = service.createCustomReminder(
            animalId = "a-1",
            title = "Hoof trim",
            description = "Front feet",
            dueDate = LocalDate(2024, 1, 31),
            isRecurring = true,
            recurrenceIntervalDays = 30
        )
        val reminder = reminderRepository.getReminderById(id).first()!!

        service.completeReminder(reminder)

        val reminders = allReminders()
        assertEquals(2, reminders.size)
        assertTrue(reminders.single { it.id == id }.isCompleted)
        val next = reminders.single { it.id != id }
        assertFalse(next.isCompleted)
        // Jan 31 + 30 days in a leap year -> Mar 1
        assertEquals(LocalDate(2024, 3, 1), next.dueDate)
        assertEquals("Hoof trim", next.title)
        assertEquals("Front feet", next.description)
        assertTrue(next.isRecurring)
        assertEquals(30, next.recurrenceIntervalDays)
    }

    @Test
    fun `recurring reminder without an interval does not schedule a follow-up`() = runTest {
        val id = service.createCustomReminder(
            animalId = null,
            title = "Check water",
            description = null,
            dueDate = LocalDate(2024, 6, 1),
            isRecurring = true,
            recurrenceIntervalDays = null
        )
        val reminder = reminderRepository.getReminderById(id).first()!!

        service.completeReminder(reminder)

        assertEquals(1, allReminders().size)
    }

    @Test
    fun `cleanup removes only completed reminders older than the cutoff`() = runTest {
        val today = DateTimeUtil.today()
        val oldCompleted = service.createCustomReminder(null, "Old done", null, today.minus(DatePeriod(days = 45)))
        val recentCompleted = service.createCustomReminder(null, "Recent done", null, today.minus(DatePeriod(days = 5)))
        val oldPending = service.createCustomReminder(null, "Old pending", null, today.minus(DatePeriod(days = 45)))
        reminderRepository.markCompleted(oldCompleted)
        reminderRepository.markCompleted(recentCompleted)

        service.cleanupOldReminders(daysOld = 30)

        val remainingIds = allReminders().map { it.id }.toSet()
        assertEquals(setOf(recentCompleted, oldPending), remainingIds)
    }

    @Test
    fun `deleteReminder removes the reminder`() = runTest {
        val id = service.createCustomReminder(null, "Temp", null, LocalDate(2024, 6, 1))

        service.deleteReminder(id)

        assertTrue(allReminders().isEmpty())
    }

    // endregion

    // region Queries

    @Test
    fun `overdue reminders are pending reminders due before today`() = runTest {
        val today = DateTimeUtil.today()
        val overdue = service.createCustomReminder(null, "Overdue", null, today.minus(DatePeriod(days = 1)))
        service.createCustomReminder(null, "Due today", null, today)
        val doneLate = service.createCustomReminder(null, "Done late", null, today.minus(DatePeriod(days = 3)))
        reminderRepository.markCompleted(doneLate)

        val result = service.getOverdueReminders().first()

        assertEquals(listOf(overdue), result.map { it.id })
    }

    @Test
    fun `upcoming reminders stop at the requested window and respect the limit`() = runTest {
        val today = DateTimeUtil.today()
        service.createCustomReminder(null, "In 2 days", null, today.plus(DatePeriod(days = 2)))
        service.createCustomReminder(null, "In 7 days", null, today.plus(DatePeriod(days = 7)))
        service.createCustomReminder(null, "In 8 days", null, today.plus(DatePeriod(days = 8)))

        val withinWeek = service.getUpcomingReminders(days = 7).first()
        assertEquals(listOf("In 2 days", "In 7 days"), withinWeek.map { it.title })

        val limited = service.getUpcomingReminders(days = 7, limit = 1).first()
        assertEquals(listOf("In 2 days"), limited.map { it.title })
    }

    // endregion

    // region Notifications

    @Test
    fun `scheduleAllNotifications hands pending reminders to the notification service`() = runTest {
        val pending = service.createCustomReminder(null, "Pending", null, LocalDate(2024, 6, 1))
        val done = service.createCustomReminder(null, "Done", null, LocalDate(2024, 6, 2))
        reminderRepository.markCompleted(done)

        service.scheduleAllNotifications()

        assertEquals(listOf(listOf(pending)), notificationService.rescheduledBatches.map { batch -> batch.map { it.id } })
    }

    @Test
    fun `permission calls are delegated to the notification service`() = runTest {
        assertFalse(service.hasNotificationPermission())

        assertTrue(service.requestNotificationPermission())

        assertTrue(service.hasNotificationPermission())
        assertEquals(1, notificationService.permissionRequests)
    }

    @Test
    fun `without a notification service permissions are reported as denied`() = runTest {
        val serviceWithoutNotifications = ReminderService(reminderRepository, speciesConfigRepository)

        assertFalse(serviceWithoutNotifications.requestNotificationPermission())
        assertFalse(serviceWithoutNotifications.hasNotificationPermission())
    }

    // endregion
}
