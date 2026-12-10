package com.example.autocare.ui

import android.app.DatePickerDialog
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.example.autocare.R
import com.example.autocare.data.local.entity.ExpenseEntity
import com.example.autocare.data.viewmodel.VehicleRecordsViewModel
import com.example.autocare.data.viewmodel.VehicleViewModel
import com.example.autocare.databinding.FragmentExpenseFormBinding
import com.example.autocare.databinding.FragmentExpenseHistoryBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

internal val expenseCategories = linkedMapOf(
    "WASH" to R.string.expense_wash,
    "PARKING" to R.string.expense_parking,
    "INSURANCE" to R.string.expense_insurance,
    "FINE" to R.string.expense_fine,
    "OTHER" to R.string.expense_other,
    "FUEL" to R.string.expense_legacy_fuel,
)

internal fun expenseArguments(vehicleId: Long, recordId: Long = 0L) =
    bundleOf("expenseVehicleId" to vehicleId, "expenseId" to recordId)

class ExpenseHistoryFragment : Fragment(R.layout.fragment_expense_history) {
    private val records by activityViewModels<VehicleRecordsViewModel>()
    private val vehicles by activityViewModels<VehicleViewModel>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentExpenseHistoryBinding.bind(view)
        var vehicleId: Long? = null
        var entries = emptyList<ExpenseEntity>()
        var categories = emptyList<String>()
        val periods = listOf(R.string.expense_all_time, R.string.expense_current_month,
            R.string.expense_last_month, R.string.expense_current_year)
        binding.periodFilter.adapter = adapter(periods.map { getString(it) })
        fun render() {
            val today = LocalDate.now()
            val month = today.withDayOfMonth(1)
            val range = when (binding.periodFilter.selectedItemPosition) {
                1 -> month..today
                2 -> month.minusMonths(1)..month.minusDays(1)
                3 -> today.withDayOfYear(1)..today
                else -> LocalDate.MIN..LocalDate.MAX
            }
            val category = categories.getOrNull(binding.categoryFilter.selectedItemPosition - 1)
            val visible = entries.filter { it.date in range && (category == null || it.category == category) }
            binding.expenseRows.removeAllViews()
            binding.emptyHistory.isVisible = visible.isEmpty()
            binding.addExpense.isEnabled = vehicleId != null
            visible.forEach { expense ->
                val row = layoutInflater.inflate(R.layout.item_expense, binding.expenseRows, false) as TextView
                val label = expenseCategories[expense.category]?.let { getString(it) } ?: expense.category
                row.text = getString(R.string.expense_line, expense.title, rubles(expense.amountKopecks),
                    label, expense.date.displayDate())
                row.setOnClickListener {
                    findNavController().navigate(R.id.expenseFormFragment, expenseArguments(expense.vehicleId, expense.id))
                }
                binding.expenseRows.addView(row)
            }
        }
        val listener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = render()
            override fun onItemSelected(parent: AdapterView<*>?, row: View?, position: Int, id: Long) = render()
        }
        binding.periodFilter.onItemSelectedListener = listener
        binding.categoryFilter.onItemSelectedListener = listener
        binding.addExpense.setOnClickListener {
            vehicleId?.let { findNavController().navigate(R.id.expenseFormFragment, expenseArguments(it)) }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vehicles.selectedVehicle.map { it?.id }.distinctUntilChanged().collectLatest { selectedId ->
                    vehicleId = selectedId
                    entries = emptyList()
                    categories = emptyList()
                    render()
                    selectedId?.let { id ->
                        records.observeExpenses(id).collect { result ->
                            val current = categories.getOrNull(binding.categoryFilter.selectedItemPosition - 1)
                            entries = result
                            val available = (expenseCategories.keys.filter { it != "FUEL" } + entries.map { it.category }).distinct()
                            if (categories != available) {
                                categories = available
                                binding.categoryFilter.adapter = adapter(listOf(getString(R.string.expense_all_categories)) +
                                    categories.map { expenseCategories[it]?.let { res -> getString(res) } ?: it })
                                binding.categoryFilter.setSelection(categories.indexOf(current) + 1)
                            }
                            render()
                        }
                    }
                }
            }
        }
    }

    private fun adapter(labels: List<String>) =
        ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, labels)
}

class ExpenseFormFragment : Fragment(R.layout.fragment_expense_form) {
    private val records by activityViewModels<VehicleRecordsViewModel>()
    private var photo: Uri? = null
    private var removePhoto = false
    private var record: ExpenseEntity? = null
    private var date = LocalDate.now()
    private var selectedCategory: String? = null
    private var binding: FragmentExpenseFormBinding? = null

    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            photo = uri
            removePhoto = false
            renderPhoto()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = FragmentExpenseFormBinding.bind(view)
        binding = b
        val args = requireArguments()
        val vehicleId = args.getLong("expenseVehicleId")
        val id = args.getLong("expenseId")
        date = savedInstanceState?.getString("expenseDate")?.let(LocalDate::parse) ?: LocalDate.now()
        photo = savedInstanceState?.getString("receipt")?.let(Uri::parse)
        removePhoto = savedInstanceState?.getBoolean("removeReceipt") ?: false
        b.saveExpense.isEnabled = false
        b.deleteExpense.isVisible = false
        b.pickReceipt.setOnClickListener { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        b.removeReceipt.setOnClickListener { photo = null; removePhoto = true; renderPhoto() }
        b.openReceipt.setOnClickListener {
            val uri = photo ?: record?.imagePath?.let { path -> Uri.fromFile(java.io.File(requireContext().filesDir, path)) }
            uri?.let { showStoredImage(it, R.string.expense_open_photo) }
        }
        b.expenseDate.setOnClickListener {
            DatePickerDialog(requireContext(), { _, year, month, day ->
                date = LocalDate.of(year, month + 1, day)
                b.expenseDate.text = date.displayDate()
            }, date.year, date.monthValue - 1, date.dayOfMonth).show()
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val old = if (id == 0L) null else records.getExpense(vehicleId, id)
            if (id != 0L && old == null) {
                toast(R.string.expense_no_record)
                findNavController().popBackStack()
                return@launch
            }
            record = old
            val categories = (expenseCategories.keys.filter { it != "FUEL" } + listOfNotNull(old?.category)).distinct()
            val labels = categories.map { expenseCategories[it]?.let(::getString) ?: it }
            selectedCategory = savedInstanceState?.getString("expenseCategoryKey")?.takeIf { it in categories }
                ?: old?.category
            fun renderName() {
                val index = categories.indexOf(selectedCategory)
                b.expenseNameOptions.setText(labels.getOrElse(index) { "" }, false)
                b.customExpenseName.isVisible = selectedCategory == "OTHER"
                b.expenseNameMenu.error = null
            }
            b.expenseNameOptions.setAdapter(ArrayAdapter(requireContext(),
                android.R.layout.simple_list_item_1, labels))
            b.expenseNameOptions.setOnItemClickListener { _, _, position, _ ->
                selectedCategory = categories[position]
                renderName()
                if (selectedCategory == "OTHER") b.expenseTitle.requestFocus()
            }
            renderName()
            if (savedInstanceState == null && old != null) {
                date = old.date
                if (old.category == "OTHER") b.expenseTitle.setText(old.title)
                b.expenseAmount.setText(java.math.BigDecimal.valueOf(old.amountKopecks, 2).toPlainString().replace('.', ','))
                b.expenseComment.setText(old.comment)
            }
            b.expenseDate.text = date.displayDate()
            renderPhoto()
            b.deleteExpense.isVisible = old != null
            b.deleteExpense.setOnClickListener {
                MaterialAlertDialogBuilder(requireContext()).setMessage(R.string.expense_confirm_delete)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.expense_delete) { _, _ ->
                        submit(b) { records.deleteExpense(vehicleId, id) }
                    }.show()
            }
            b.saveExpense.isEnabled = true
            b.saveExpense.setOnClickListener {
                val category = selectedCategory
                if (category == null) {
                    b.expenseNameMenu.error = getString(R.string.expense_choose_name)
                    return@setOnClickListener
                }
                val title = when {
                    category == "OTHER" -> b.expenseTitle.text.toString().trim()
                    old != null && category == old.category -> old.title
                    else -> labels[categories.indexOf(category)]
                }
                val amount = runCatching {
                    b.expenseAmount.text.toString().trim().replace(',', '.').toBigDecimal().movePointRight(2).longValueExact()
                }.getOrNull()
                if (title.isEmpty()) {
                    b.expenseTitle.error = getString(R.string.expense_required)
                    return@setOnClickListener
                }
                if (amount == null || amount <= 0) {
                    b.expenseAmount.error = getString(R.string.expense_bad_amount)
                    return@setOnClickListener
                }
                val expense = (old ?: ExpenseEntity(vehicleId = vehicleId, category = "", title = title,
                    amountKopecks = amount, date = date)).copy(
                    title = title, amountKopecks = amount, date = date,
                    category = category,
                    comment = b.expenseComment.text.toString().trim().ifEmpty { null },
                    imagePath = old?.imagePath?.takeUnless { removePhoto },
                )
                val selectedPhoto = photo
                submit(b) { records.saveExpense(expense, selectedPhoto) }
            }
        }
    }

    private fun submit(b: FragmentExpenseFormBinding, action: suspend () -> Unit) {
        b.saveExpense.isEnabled = false
        b.deleteExpense.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                action()
                findNavController().popBackStack()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                toast(R.string.expense_error)
                b.saveExpense.isEnabled = true
                b.deleteExpense.isEnabled = true
            }
        }
    }

    private fun renderPhoto() {
        val attached = photo != null || (!removePhoto && record?.imagePath != null)
        binding?.openReceipt?.isVisible = attached
        binding?.removeReceipt?.isVisible = attached
    }

    private fun toast(message: Int) = Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("expenseDate", date.toString())
        outState.putString("receipt", photo?.toString())
        outState.putBoolean("removeReceipt", removePhoto)
        outState.putString("expenseCategoryKey", selectedCategory)
    }

    override fun onDestroyView() {
        binding = null
        super.onDestroyView()
    }
}
