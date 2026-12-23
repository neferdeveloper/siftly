package com.swipedelete.app.ui.main

import androidx.activity.viewModels
import android.os.Bundle
import android.view.View
import android.view.animation.OvershootInterpolator
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.swipedelete.app.R
import com.swipedelete.app.data.repository.MediaRepository
import com.swipedelete.app.databinding.ActivityMainBinding
import com.swipedelete.app.ui.duplicates.DuplicateFinderFragment
import com.swipedelete.app.ui.duplicates.DuplicateScanViewModel
import com.swipedelete.app.ui.settings.SettingsFragment
import com.swipedelete.app.ui.trash.TrashFragment
import com.swipedelete.app.utils.LiquidGlass
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val duplicateScan: DuplicateScanViewModel by viewModels()
    private var currentTab = 0 // 0=Home, 1=Swipe, 2=Trash, 3=Settings

    private val trashViewModel: com.swipedelete.app.ui.trash.TrashViewModel by viewModels()
    private val expiredDeleteLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        trashViewModel.completePendingDelete(result.resultCode == RESULT_OK,
            onNeedsPermission = ::launchExpiredDelete)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        LiquidGlass.attach(
            binding.bottomNavBlur,
            binding.blurTarget,
            LiquidGlass.RADIUS_NAV,
            window.decorView.background
        )

        setupBottomNav()
        setupUndoButton()
        setupScanBar()

        currentTab = savedInstanceState?.getInt("current_tab", 0) ?: 0
        if (savedInstanceState == null) navigateToTab(0) else updateNavHighlight(currentTab)
        trashViewModel.error.observe(this) { failed ->
            if (failed == true) {
                android.widget.Toast.makeText(this, R.string.operation_failed, android.widget.Toast.LENGTH_LONG).show()
                trashViewModel.consumeError()
            }
        }
        if (savedInstanceState == null) cleanupExpiredTrashOnOpen()
    }

    private fun setupScanBar() {
        val manager = supportFragmentManager
        fun showProgress() {
            val status = duplicateScan.progress.value ?: return
            val visible = status.running && manager.findFragmentById(R.id.fragment_container) !is DuplicateFinderFragment
            if (binding.duplicateScanBar.isVisible != visible) {
                binding.duplicateScanBar.isVisible = visible
                val space = if (visible) resources.getDimensionPixelSize(R.dimen.duplicate_bar_height) else 0
                binding.fragmentContainer.updateLayoutParams<android.view.ViewGroup.MarginLayoutParams> {
                    bottomMargin = space
                }
                binding.btnNavUndo.translationY = -space.toFloat()
            }
            if (!visible) return
            binding.duplicateBarProgress.isIndeterminate = status.total == 0
            binding.duplicateBarProgress.max = status.total.coerceAtLeast(1)
            binding.duplicateBarProgress.progress = status.scanned
            binding.duplicateBarPercent.text = if (status.total == 0) "…" else getString(R.string.duplicate_percent,
                (status.scanned * 100L / status.total.coerceAtLeast(1)).toInt())
        }
        duplicateScan.progress.observe(this) { showProgress() }
        manager.addOnBackStackChangedListener { showProgress() }
        binding.duplicateScanBar.setOnClickListener {
            if (!manager.isStateSaved && manager.findFragmentById(R.id.fragment_container) !is DuplicateFinderFragment) {
                manager.beginTransaction().replace(R.id.fragment_container, DuplicateFinderFragment())
                    .addToBackStack("duplicates").commit()
            }
        }
    }

    private fun launchExpiredDelete(sender: android.content.IntentSender) {
        expiredDeleteLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(sender).build())
    }

    private fun cleanupExpiredTrashOnOpen() {
        lifecycleScope.launch {
            val expired = MediaRepository(applicationContext).expiredTrash()
            if (expired.isEmpty() || isFinishing) return@launch
            androidx.appcompat.app.AlertDialog.Builder(this@MainActivity)
                .setTitle(R.string.expired_trash_title)
                .setMessage(getString(R.string.expired_trash_message, expired.size))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.confirm) { _, _ ->
                    trashViewModel.deleteMultiple(expired, onNeedsPermission = ::launchExpiredDelete)
                }.show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("current_tab", currentTab)
        super.onSaveInstanceState(outState)
    }

    private fun setupBottomNav() {
        binding.navHome.setOnClickListener { bounceNavIcon(binding.navIconHome); navigateToTab(0) }
        binding.navSwipe.setOnClickListener { bounceNavIcon(binding.navIconSwipe); navigateToTab(1) }
        binding.navTrash.setOnClickListener { bounceNavIcon(binding.navIconTrash); navigateToTab(2) }
        binding.navSettings.setOnClickListener { bounceNavIcon(binding.navIconSettings); navigateToTab(3) }
    }

    private fun setupUndoButton() {
        binding.btnNavUndo.setOnClickListener { v ->
            v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(OvershootInterpolator()).start()
            }.start()
            val swipe = supportFragmentManager.fragments
                .filterIsInstance<SwipeFragment>()
                .firstOrNull { it.isAdded }
            swipe?.undoLastSwipe()
        }
    }

    fun setUndoAvailable(available: Boolean) {
        binding.btnNavUndo.visibility = if (available) View.VISIBLE else View.GONE
        binding.btnNavUndo.isEnabled = available
        binding.btnNavUndo.alpha = if (available) 1f else 0.35f
    }

    /** Bounce micro-interaction on nav icon press */
    private fun bounceNavIcon(icon: View) {
        icon.animate()
            .scaleX(0.75f).scaleY(0.75f)
            .setDuration(80)
            .withEndAction {
                icon.animate()
                    .scaleX(1.15f).scaleY(1.15f)
                    .setDuration(180)
                    .setInterpolator(OvershootInterpolator(2.5f))
                    .withEndAction {
                        icon.animate()
                            .scaleX(1f).scaleY(1f)
                            .setDuration(100)
                            .start()
                    }.start()
            }.start()
    }

    fun navigateToTab(tab: Int) {
        if (tab == currentTab && supportFragmentManager.findFragmentById(R.id.fragment_container) != null &&
            supportFragmentManager.backStackEntryCount == 0) return
        setUndoAvailable(false)
        val prevTab = currentTab
        currentTab = tab
        val fragment: Fragment = when (tab) {
            0 -> HomeFragment()
            1 -> SwipeFragment()
            2 -> TrashFragment()
            3 -> SettingsFragment()
            else -> HomeFragment()
        }

        // Directional slide based on tab order
        val goingRight = tab > prevTab
        val enterAnim = if (goingRight) R.anim.slide_in_right else R.anim.slide_in_left
        val exitAnim  = if (goingRight) R.anim.slide_out_left  else R.anim.slide_out_right

        supportFragmentManager.popBackStack(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(enterAnim, exitAnim)
            .replace(R.id.fragment_container, fragment)
            .commit()

        updateNavHighlight(tab)
    }

    /** Navigate to swipe screen and pre-select a tab filter (0=all, 1=photos, 2=videos) */
    fun navigateToSwipe(filterTab: Int, fromDate: Long? = null, toDate: Long? = null) {
        val fragment = SwipeFragment().apply {
            arguments = Bundle().apply {
                putInt("initial_filter", filterTab)
                if (fromDate != null && toDate != null) {
                    putLong("from_date", fromDate)
                    putLong("to_date", toDate)
                }
            }
        }
        val prevTab = currentTab
        currentTab = 1
        val goingRight = 1 > prevTab
        val enterAnim = if (goingRight) R.anim.slide_in_right else R.anim.slide_in_left
        val exitAnim  = if (goingRight) R.anim.slide_out_left  else R.anim.slide_out_right

        supportFragmentManager.popBackStack(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(enterAnim, exitAnim)
            .replace(R.id.fragment_container, fragment)
            .commit()
        updateNavHighlight(1)
        bounceNavIcon(binding.navIconSwipe)
    }

    private fun updateNavHighlight(selected: Int) {
        val primaryColor = ContextCompat.getColor(this, R.color.nav_ink)
        val muted = ContextCompat.getColor(this, R.color.text_secondary)
        val tabs = listOf(binding.navHome, binding.navSwipe, binding.navTrash, binding.navSettings)
        val icons = listOf(binding.navIconHome, binding.navIconSwipe, binding.navIconTrash, binding.navIconSettings)
        val labels = listOf(binding.navLabelHome, binding.navLabelSwipe, binding.navLabelTrash, binding.navLabelSettings)

        tabs.forEachIndexed { index, tab ->
            val active = index == selected
            val tint = if (active) primaryColor else muted
            tab.isSelected = active
            tab.setBackgroundResource(if (active) R.drawable.bg_nav_selected else android.R.color.transparent)
            icons[index].setColorFilter(tint)
            labels[index].setTextColor(tint)
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack()
        } else if (currentTab != 0) {
            navigateToTab(0)
        } else {
            super.onBackPressed()
        }
    }
}
