package com.swipedelete.app.ui.settings

import android.os.Bundle
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.swipedelete.app.R
import com.swipedelete.app.SwipeDeleteApplication
import com.swipedelete.app.data.db.AppDatabase
import com.swipedelete.app.databinding.FragmentSettingsBinding
import com.swipedelete.app.utils.AppPreferences
import com.swipedelete.app.utils.LiquidGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsFragment : Fragment(R.layout.fragment_settings) {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!
    private lateinit var prefs: AppPreferences

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentSettingsBinding.bind(view)
        prefs = AppPreferences(requireContext())

        (view.findViewById<View>(R.id.design_credit) as? android.widget.TextView)?.movementMethod =
            android.text.method.LinkMovementMethod.getInstance()
        val app = requireActivity().application as SwipeDeleteApplication
        binding.appearance.check(if (app.oneUi) R.id.appearance_one else R.id.appearance_normal)
        binding.appearance.setOnCheckedChangeListener { _, id ->
            when (id) {
                R.id.appearance_one -> app.selectAppearance(true)
                R.id.appearance_normal -> app.selectAppearance(false)
            }
        }
        setupUI()
        LiquidGlass.clipCircleButtons(view)
    }

    private fun setupUI() {
        // ─── Hide Duration ───────────────────────────
        val hideDays = prefs.hideDurationDays
        binding.seekbarHideDuration.progress = hideDays - 1
        binding.tvHideDurationValue.text = getString(R.string.settings_hide_days, hideDays)
        binding.tvHideDurationValue.setTextColor(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.accent_text))

        binding.seekbarHideDuration.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val days = progress + 1
                binding.tvHideDurationValue.text = getString(R.string.settings_hide_days, days)
                binding.tvHideDurationValue.setTextColor(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.accent_text))
                prefs.hideDurationDays = days
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // ─── Trash Duration ───────────────────────────
        val trashDays = prefs.trashDurationDays
        binding.seekbarTrashDuration.progress = trashDays - 1
        binding.tvTrashDurationValue.text = getString(R.string.settings_hide_days, trashDays)
        binding.tvTrashDurationValue.setTextColor(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.secondary))
        binding.tvTrashDurationDesc.text = getString(R.string.settings_auto_delete_desc)

        binding.seekbarTrashDuration.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val days = progress + 1
                binding.tvTrashDurationValue.text = getString(R.string.settings_hide_days, days)
                binding.tvTrashDurationValue.setTextColor(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.secondary))
                binding.tvTrashDurationDesc.text = getString(R.string.settings_auto_delete_desc)
                prefs.trashDurationDays = days
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // ─── Swipe Threshold ───────────────────────────
        val threshold = prefs.swipeThresholdPercent
        binding.seekbarSwipeThreshold.progress = threshold - 15 // min = 15
        binding.tvSwipeThresholdValue.text = sensitivityLabel(threshold)
        binding.tvSwipeThresholdValue.setTextColor(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.tertiary))

        val db = AppDatabase.getInstance(requireContext())
        viewLifecycleOwner.lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) { db.skippedDao().deleteExpired(); db.skippedDao().getAllIds().size }
            if (!isAdded) return@launch
            binding.tvResetSkippedDesc.text = getString(
                R.string.settings_reset_skipped_desc,
                prefs.hideDurationDays,
                count
            )
        }

        binding.seekbarSwipeThreshold.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = progress + 15
                binding.tvSwipeThresholdValue.text = sensitivityLabel(pct)
                binding.tvSwipeThresholdValue.setTextColor(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.tertiary))
                prefs.swipeThresholdPercent = pct
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // ─── Reset Skipped ───────────────────────────
        binding.rowResetSkipped.setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle(getString(R.string.settings_reset_skipped))
                .setMessage(getString(R.string.settings_reset_confirm))
                .setPositiveButton(getString(R.string.confirm)) { _, _ ->
                    resetSkipped()
                }
                .setNegativeButton(getString(R.string.cancel), null)
                .show()
        }
    }

    private fun sensitivityLabel(percent: Int): String = when {
        percent < 25 -> getString(R.string.settings_sensitivity_low)
        percent < 40 -> getString(R.string.settings_sensitivity_mid)
        else -> getString(R.string.settings_sensitivity_high)
    }

    private fun resetSkipped() {
        val db = AppDatabase.getInstance(requireContext())
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            db.skippedDao().deleteAll()
            withContext(Dispatchers.Main) {
                if (isAdded) {
                    binding.tvResetSkippedDesc.text = getString(R.string.settings_reset_skipped_desc, prefs.hideDurationDays, 0)
                    Toast.makeText(requireContext(), getString(R.string.reset_done), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
