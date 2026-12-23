package com.swipedelete.app.ui.main

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.swipedelete.app.R
import com.swipedelete.app.databinding.FragmentDateRangeBinding
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class DateRangeFragment : Fragment(R.layout.fragment_date_range) {

    private var _binding: FragmentDateRangeBinding? = null
    private val binding get() = _binding!!
    private val shown = Calendar.getInstance()
    private var pickingEnd = false
    private var startMillis: Long? = null
    private var endMillis: Long? = null
    private val dayFormat = SimpleDateFormat("d MMMM yyyy", Locale("tr"))
    private val monthFormat = SimpleDateFormat("MMMM yyyy", Locale("tr"))

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentDateRangeBinding.bind(view)
        listOf("Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz").forEach { label ->
            binding.weekdayRow.addView(dayLabel(label))
        }
        binding.btnBack.setOnClickListener {
            if (pickingEnd) {
                pickingEnd = false
                endMillis = null
                render()
            } else parentFragmentManager.popBackStack()
        }
        binding.btnPrevMonth.setOnClickListener { shiftMonth(-1) }
        binding.btnNextMonth.setOnClickListener { shiftMonth(1) }
        binding.btnNext.setOnClickListener { onPrimary() }
        render()
    }

    private fun dayLabel(label: String) = TextView(requireContext()).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = 11f
        setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun shiftMonth(delta: Int) {
        shown.add(Calendar.MONTH, delta)
        render()
    }

    private fun onPrimary() {
        val start = startMillis ?: return
        if (!pickingEnd) {
            pickingEnd = true
            render()
            return
        }
        val end = endMillis ?: return
        if (end < start) return
        (activity as? MainActivity)?.navigateToSwipe(0, start, endOfDay(end))
    }

    private fun render() {
        binding.tvTitle.setText(if (pickingEnd) R.string.date_pick_end_title else R.string.date_pick_start_title)
        val compact = resources.configuration.screenHeightDp < 710
        binding.tvSubtitle.visibility = if (compact) View.GONE else View.VISIBLE
        binding.tvSubtitle.setText(if (pickingEnd) R.string.date_pick_end_desc else R.string.date_pick_start_desc)
        val start = startMillis
        val end = endMillis
        binding.rangeSummary.visibility = if (start == null) View.GONE else View.VISIBLE
        binding.tvRangeLabel.visibility = if (compact) View.GONE else View.VISIBLE
        binding.tvSelected.gravity = if (compact) Gravity.CENTER else Gravity.START
        binding.tvRangeLabel.setText(when {
            start != null && end != null -> R.string.chosen_date_range
            else -> R.string.date_start_label
        })
        binding.btnNext.setText(if (pickingEnd) R.string.date_apply_range else R.string.date_go_end)
        binding.stepEnd.setBackgroundColor(ContextCompat.getColor(requireContext(), if (pickingEnd) R.color.primary else R.color.surface_bright))
        val selected = if (pickingEnd) endMillis else startMillis
        binding.btnNext.isEnabled = selected != null
        binding.btnNext.alpha = if (selected != null) 1f else 0.42f
        binding.tvSelected.text = when {
            start != null && end != null -> DateRangeLabel.format(start, end)
            start != null && pickingEnd -> getString(R.string.starting_from, dayFormat.format(start))
            else -> start?.let { dayFormat.format(it) }.orEmpty()
        }
        binding.tvMonth.text = monthFormat.format(shown.time).replaceFirstChar { it.titlecase(Locale("tr")) }
        drawDays()
    }

    private fun drawDays() {
        binding.calendarGrid.removeAllViews()
        val cursor = (shown.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
        val offset = (cursor.get(Calendar.DAY_OF_WEEK) + 5) % 7
        val weeks = (offset + cursor.getActualMaximum(Calendar.DAY_OF_MONTH) + 6) / 7
        cursor.add(Calendar.DAY_OF_MONTH, -offset)
        repeat(weeks) {
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(if (resources.configuration.screenHeightDp < 740) 39 else 46))
            }
            repeat(7) {
                val day = cursor.clone() as Calendar
                val millis = startOfDay(day)
                val chosen = millis == startMillis || millis == endMillis
                row.addView(TextView(requireContext()).apply {
                    text = day.get(Calendar.DAY_OF_MONTH).toString()
                    gravity = Gravity.CENTER
                    textSize = 14f
                    isEnabled = !pickingEnd || millis >= (startMillis ?: Long.MIN_VALUE)
                    isSelected = chosen
                    contentDescription = dayFormat.format(millis)
                    alpha = when {
                        !isEnabled -> 0.22f
                        !chosen && day.get(Calendar.MONTH) != shown.get(Calendar.MONTH) -> 0.5f
                        else -> 1f
                    }
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                    if (chosen) {
                        setBackgroundResource(R.drawable.bg_day_selected)
                        setTextColor(ContextCompat.getColor(requireContext(), R.color.action_ink))
                    } else {
                        setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
                    }
                    setOnClickListener {
                        if (pickingEnd && startMillis != null && millis < startMillis!!) return@setOnClickListener
                        if (pickingEnd) endMillis = millis else startMillis = millis
                        render()
                    }
                })
                cursor.add(Calendar.DAY_OF_MONTH, 1)
            }
            binding.calendarGrid.addView(row)
        }
    }

    private fun startOfDay(calendar: Calendar) = calendar.apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun endOfDay(millis: Long) = Calendar.getInstance().apply {
        timeInMillis = millis
        set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59)
        set(Calendar.SECOND, 59); set(Calendar.MILLISECOND, 999)
    }.timeInMillis

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
