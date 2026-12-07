package com.orbit.browser.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.orbit.browser.R
import com.orbit.browser.databinding.ActivityAboutBinding

/**
 * 앱 정보 화면.
 */
class AboutActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAboutBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupSystemBars()

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.aboutContent.limitContentWidth()

        binding.versionPill.text = getString(R.string.version_label, com.orbit.browser.BuildConfig.VERSION_NAME)
        binding.versionPill.setOnClickListener { onVersionTap() }
        binding.aboutSourceValue.text = getString(R.string.about_source_url).removePrefix("https://")
        binding.aboutContactValue.text = getString(R.string.about_contact_url).removePrefix("https://")
        binding.aboutSource.setOnClickListener { open(getString(R.string.about_source_url)) }
        binding.aboutContact.setOnClickListener { open(getString(R.string.about_contact_url)) }
    }

    private var taps = 0
    private var toast: android.widget.Toast? = null

    /** 버전을 10번 누르면 설정에 "개발자용 고급 설정"이 나타난다 (W29). 한 번 켜지면 그 메뉴에서 끌 때까지 남는다. */
    private fun onVersionTap() {
        val prefs = com.orbit.browser.data.Prefs(this)
        val text = when {
            prefs.devOptions -> getString(R.string.dev_already)
            ++taps >= DEV_TAPS -> { prefs.devOptions = true; getString(R.string.dev_unlocked) }
            taps >= DEV_TAPS - 5 -> getString(R.string.dev_unlock_steps, DEV_TAPS - taps)
            else -> return
        }
        toast?.cancel()
        toast = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).also { it.show() }
    }

    /** 주소를 이 앱의 새 탭으로 연다. */
    private fun open(url: String) {
        startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                .setClass(this, MainActivity::class.java)
        )
        finish()
    }

    companion object {
        private const val DEV_TAPS = 10
    }

    private fun setupSystemBars() {
        val isNight = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isNight
        controller.isAppearanceLightNavigationBars = !isNight
    }
}
