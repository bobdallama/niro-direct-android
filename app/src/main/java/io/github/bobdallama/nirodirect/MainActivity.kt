package io.github.bobdallama.nirodirect

import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

class MainActivity : ComponentActivity() {
    private val model: CarViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val s by model.state.collectAsState()
            NiroApp(s, Actions(
                signIn = model::signIn, setRegion = model::setRegion, enterPin = model::enterPin, cancelPin = model::cancelPin, sendCode = model::sendCode, verify = model::verify, back = model::backToSignIn, demo = model::startDemo,
                refresh = model::refresh, setTemp = model::setTemp, setMinutes = model::setMinutes, signOut = model::signOut,
                run = { c -> if (c == Command.UNLOCK) confirmOwner { model.run(c) } else model.run(c) },
            ))
        }
    }

    /** Unlocking always needs a fingerprint, face or the phone's PIN. Without a screen lock it is refused. */
    private fun confirmOwner(then: () -> Unit) {
        val how = BIOMETRIC_STRONG or DEVICE_CREDENTIAL
        if (getSystemService(BiometricManager::class.java).canAuthenticate(how) != BiometricManager.BIOMETRIC_SUCCESS) {
            Toast.makeText(this, "Set up a screen lock on this phone to unlock the car.", Toast.LENGTH_LONG).show()
            return
        }
        BiometricPrompt.Builder(this).setTitle("Unlock the car?").setSubtitle("This leaves the car unlocked.").setAllowedAuthenticators(how).build()
            .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = then()
            })
    }
}
