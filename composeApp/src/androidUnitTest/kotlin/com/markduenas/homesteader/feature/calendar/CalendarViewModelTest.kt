package com.markduenas.homesteader.feature.calendar

import cafe.adriel.voyager.core.model.screenModelScope
import com.markduenas.homesteader.TestData
import com.markduenas.homesteader.core.util.DateTimeUtil
import com.markduenas.homesteader.data.repository.AnimalRepository
import com.markduenas.homesteader.data.repository.ReminderRepository
import com.markduenas.homesteader.data.repository.SpeciesConfigRepository
import com.markduenas.homesteader.data.repository.TestDatabaseHelper
import com.markduenas.homesteader.domain.model.ReminderType
import com.markduenas.homesteader.domain.service.ReminderService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests for CalendarViewModel with real repositories on an in-memory SQLite database.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CalendarViewModelTest {

    private lateinit var animalRepository: AnimalRepository
    private lateinit var reminderRepository: ReminderRepository
    private lateinit var reminderService: ReminderService

    private val today = DateTimeUtil.today()
    private val viewModels = mutableListOf<CalendarViewModel>()

    @Before
    fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val database = TestDatabaseHelper.createInMemoryDatabase()
        animalRepository = AnimalRepository(database.animalQueries)
        reminderRepository = ReminderRepository(database.reminderQueries)
        reminderService = ReminderService(reminderRepository, SpeciesConfigRepository(database.speciesConfigQueries))
    }

    @After
    fun tearDown() {
        // Stop the view models' database collectors and wait for them before restoring Main.
        // Voyager shares one scope per ScreenModel class, so cancel its jobs, not the scope.
        runBlocking {
            viewModels.forEach { viewModel ->
                viewModel.screenModelScope.coroutineContext.job.children.toList().forEach { it.cancelAndJoin() }
            }
        }
        Dispatchers.resetMain()
    }

    private fun createViewModel() =
        CalendarViewModel(reminderRepository, reminderService, animalRepository).also { viewModels.add(it) }

    private suspend fun addReminder(title: String, dueDate: LocalDate, animalId: String? = null): String =
        reminderRepository.insertReminder(
            animalId = animalId,
            title = title,
            description = null,
            reminderType = ReminderType.CUSTOM,
            dueDate = dueDate
        )

    private suspend fun CalendarViewModel.loaded(): CalendarState = state.first { !it.isLoading }

    @Test
    fun `loads pending reminders grouped by date with overdue flag and animal name`() = runTest {
        animalRepository.insertAnimal(TestData.createAnimal(id = "cow-1", name = "Bessie"))
        val yesterday = today.minus(DatePeriod(days = 1))
        addReminder("Overdue check", yesterday, animalId = "cow-1")
        addReminder("Due today", today)
        val done = addReminder("Already done", today)
        reminderRepository.markCompleted(done)

        val state = createViewModel().loaded()

        assertEquals(setOf("Overdue check", "Due today"), state.reminders.map { it.title }.toSet())
        val overdue = state.reminders.single { it.title == "Overdue check" }
        assertTrue(overdue.isOverdue)
        assertEquals("Bessie", overdue.animalName)
        val dueToday = state.reminders.single { it.title == "Due today" }
        assertFalse(dueToday.isOverdue)
        assertEquals(listOf("Due today"), state.remindersByDate[today]?.map { it.title })
        assertEquals(listOf("Due today"), state.remindersForSelectedDate.map { it.title })
    }

    @Test
    fun `selecting a date shows that date's reminders`() = runTest {
        val yesterday = today.minus(DatePeriod(days = 1))
        addReminder("Yesterday task", yesterday)
        val viewModel = createViewModel()
        viewModel.loaded()

        viewModel.handleIntent(CalendarIntent.SelectDate(yesterday))

        val state = viewModel.state.value
        assertEquals(yesterday, state.selectedDate)
        assertEquals(listOf("Yesterday task"), state.remindersForSelectedDate.map { it.title })
    }

    @Test
    fun `selecting a date without reminders shows an empty list`() = runTest {
        addReminder("Today task", today)
        val viewModel = createViewModel()
        viewModel.loaded()

        viewModel.handleIntent(CalendarIntent.SelectDate(today.plus(DatePeriod(days = 3))))

        assertTrue(viewModel.state.value.remindersForSelectedDate.isEmpty())
    }

    @Test
    fun `next month loads reminders for the following month`() = runTest {
        val nextMonth = today.plus(DatePeriod(months = 1))
        val midNextMonth = LocalDate(nextMonth.year, nextMonth.monthNumber, 15)
        addReminder("Next month task", midNextMonth)
        val viewModel = createViewModel()
        assertFalse(viewModel.loaded().reminders.any { it.title == "Next month task" })

        viewModel.handleIntent(CalendarIntent.NextMonth)

        val state = viewModel.state.first { !it.isLoading && it.reminders.any { r -> r.title == "Next month task" } }
        assertEquals(nextMonth, state.currentMonth)
    }

    @Test
    fun `previous month moves the visible month back by one`() = runTest {
        val viewModel = createViewModel()
        viewModel.loaded()

        viewModel.handleIntent(CalendarIntent.PreviousMonth)

        val state = viewModel.loaded()
        assertEquals(today.minus(DatePeriod(months = 1)), state.currentMonth)
    }

    @Test
    fun `completing a reminder removes it from the calendar`() = runTest {
        val id = addReminder("Finish me", today)
        val viewModel = createViewModel()
        assertEquals(1, viewModel.loaded().reminders.size)

        viewModel.handleIntent(CalendarIntent.CompleteReminder(id))

        viewModel.state.first { !it.isLoading && it.reminders.isEmpty() }
        assertTrue(reminderRepository.getReminderById(id).first()!!.isCompleted)
    }

    @Test
    fun `deleting a reminder removes it from the calendar`() = runTest {
        val id = addReminder("Delete me", today)
        val viewModel = createViewModel()
        assertEquals(1, viewModel.loaded().reminders.size)

        viewModel.handleIntent(CalendarIntent.DeleteReminder(id))

        viewModel.state.first { !it.isLoading && it.reminders.isEmpty() }
        assertEquals(null, reminderRepository.getReminderById(id).first())
    }

    @Test
    fun `adding a reminder closes the dialog and shows the new reminder`() = runTest {
        val viewModel = createViewModel()
        viewModel.loaded()
        viewModel.handleIntent(CalendarIntent.ShowAddReminder)
        assertTrue(viewModel.state.value.showAddReminderDialog)

        viewModel.handleIntent(
            CalendarIntent.AddReminder(
                title = "Order feed",
                description = "20 bags",
                dueDate = today,
                animalId = null,
                isRecurring = false,
                recurrenceIntervalDays = null
            )
        )

        val state = viewModel.state.first {
            !it.isLoading && it.reminders.isNotEmpty() && !it.showAddReminderDialog
        }
        assertFalse(state.showAddReminderDialog)
        val added = state.reminders.single()
        assertEquals("Order feed", added.title)
        assertEquals(ReminderType.CUSTOM, added.reminderType)
    }

    @Test
    fun `hiding the add dialog closes it`() = runTest {
        val viewModel = createViewModel()
        viewModel.handleIntent(CalendarIntent.ShowAddReminder)

        viewModel.handleIntent(CalendarIntent.HideAddReminder)

        assertFalse(viewModel.state.value.showAddReminderDialog)
    }
}
