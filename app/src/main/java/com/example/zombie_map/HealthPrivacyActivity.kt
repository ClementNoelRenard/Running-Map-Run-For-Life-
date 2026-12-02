package com.example.zombie_map

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.example.zombie_map.databinding.ActivityHealthPrivacyBinding

/**
 * Explique ce que RunningMap fait avec Santé Connect. Android exige cette page pour accorder
 * les permissions de santé ; elle est aussi accessible depuis les réglages de Santé Connect.
 */
class HealthPrivacyActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val binding = ActivityHealthPrivacyBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val initialTop = binding.content.paddingTop
        val initialBottom = binding.content.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.content) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(top = initialTop + bars.top, bottom = initialBottom + bars.bottom)
            insets
        }
        binding.btnClose.setOnClickListener { finish() }
    }
}
