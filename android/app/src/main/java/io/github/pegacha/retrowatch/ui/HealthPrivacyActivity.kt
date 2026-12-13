package io.github.pegacha.retrowatch.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.pegacha.retrowatch.RetroWatchApplication
import io.github.pegacha.retrowatch.ui.theme.RetroWatchTheme

/**
 * Health Connect opens this to show the user what RetroWatch does with health data,
 * before and after they grant access.
 */
class HealthPrivacyActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appearance = (application as RetroWatchApplication).appearanceStore.appearance.value
        setContent {
            RetroWatchTheme(appearance) {
                Surface {
                    Column(
                        modifier = Modifier
                            .safeDrawingPadding()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("RetroWatch and your health data", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "RetroWatch copies what your watch records (steps, distance, calories, heart rate, " +
                                "blood pressure, blood oxygen and sleep) into Health Connect, so other health apps can use it.",
                        )
                        Text("It only writes to Health Connect. It never reads your health data from it.")
                        Text("The data stays on your phone: RetroWatch has no account and no server, and sends it nowhere else.")
                        TextButton(onClick = ::finish) { Text("Close") }
                    }
                }
            }
        }
    }
}
