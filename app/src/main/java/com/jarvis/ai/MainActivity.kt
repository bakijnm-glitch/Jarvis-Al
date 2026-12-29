
package com.jarvis.ai

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.util.Log

import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.initialize

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

import org.json.JSONArray
import org.json.JSONObject

import java.util.Locale

class MainActivity : Activity() {

    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var firebaseReady = false

    private lateinit var statusText: TextView
    private lateinit var resultText: TextView

    private val microphoneRequestCode = 100

    private val aiScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // Sohbet hafızası
    private val conversationHistory =
        mutableListOf<Pair<String, String>>()

    private val preferences by lazy {
        getSharedPreferences("JarvisMemory", MODE_PRIVATE)
    }

    private val model by lazy {
        Firebase.ai(
            backend = GenerativeBackend.googleAI()
        ).generativeModel("gemini-3.8-flash")
    }

    private val appList = listOf(
        Triple("spotify", "com.spotify.music", "Spotify"),
        Triple("youtube music", "com.google.android.apps.youtube.music", "YouTube Music"),
        Triple("youtube müzik", "com.google.android.apps.youtube.music", "YouTube Music"),
        Triple("youtube", "com.google.android.youtube", "YouTube"),
        Triple("whatsapp", "com.whatsapp", "WhatsApp"),
        Triple("instagram", "com.instagram.android", "Instagram"),
        Triple("facebook", "com.facebook.katana", "Facebook"),
        Triple("telegram", "org.telegram.messenger", "Telegram"),
        Triple("chrome", "com.android.chrome", "Chrome"),
        Triple("galeri", "com.sec.android.gallery3d", "Galeri"),
        Triple("kamera", "com.sec.android.app.camera", "Kamera"),
        Triple("ayarlar", "com.android.settings", "Ayarlar"),
        Triple("haritalar", "com.google.android.apps.maps", "Google Haritalar")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        loadConversationHistory()

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 32, 32, 32)
        }

        val titleText = TextView(this).apply {
            text = "JARVIS IS ONLINE"
            textSize = 26f
            gravity = Gravity.CENTER
        }

        statusText = TextView(this).apply {
            text = "Sistem başlatılıyor..."
            textSize = 18f
            gravity = Gravity.CENTER
        }

        resultText = TextView(this).apply {
            text = "Komutunu bekliyorum."
            textSize = 18f
            gravity = Gravity.CENTER
        }

        val microphoneButton = Button(this).apply {
            text = "KONUŞ"
            setOnClickListener {
                startListening()
            }
        }

        val clearMemoryButton = Button(this).apply {
            text = "HAFIZAYI TEMİZLE"
            setOnClickListener {
                conversationHistory.clear()
                preferences.edit()
                    .remove("conversation")
                    .apply()

                resultText.text = "Sohbet hafızası temizlendi."
                statusText.text = "Hafıza sıfırlandı."
                speak("Sohbet hafızasını temizledim.")
            }
        }

        layout.addView(titleText)
        layout.addView(statusText)
        layout.addView(resultText)
        layout.addView(microphoneButton)
        layout.addView(clearMemoryButton)

        setContentView(layout)

        initializeFirebase()
        initializeTextToSpeech()
        initializeSpeechRecognition()
    }

    // Kayıtlı sohbetleri yükle
    private fun loadConversationHistory() {
        try {
            val saved = preferences.getString("conversation", "[]")
            val array = JSONArray(saved)

            conversationHistory.clear()

            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)

                conversationHistory.add(
                    Pair(
                        item.getString("user"),
                        item.getString("jarvis")
                    )
                )
            }

        } catch (e: Exception) {
            Log.e("Jarvis", "Hafıza yükleme hatası", e)
        }
    }

    // Sohbetleri telefona kaydet
    private fun saveConversationHistory() {
        try {
            val array = JSONArray()

            conversationHistory.forEach { conversation ->
                val item = JSONObject()

                item.put("user", conversation.first)
                item.put("jarvis", conversation.second)

                array.put(item)
            }

            preferences.edit()
                .putString("conversation", array.toString())
                .apply()

        } catch (e: Exception) {
            Log.e("Jarvis", "Hafıza kayıt hatası", e)
        }
    }

    private fun initializeFirebase() {
        try {
            Firebase.initialize(context = this)

            FirebaseAppCheck.getInstance()
                .installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )

            firebaseReady = true
            statusText.text = "Firebase bağlantısı hazır."

        } catch (e: Exception) {
            firebaseReady = false
            statusText.text = "Firebase başlatılamadı."

            resultText.text = e.toString()
            Log.e("Jarvis", "Firebase hatası", e)
        }
    }

    private fun initializeTextToSpeech() {
        textToSpeech = TextToSpeech(this) { status ->

            if (status == TextToSpeech.SUCCESS) {

                val languageResult =
                    textToSpeech?.setLanguage(Locale("tr", "TR"))

                ttsReady =
                    languageResult != null &&
                    languageResult >= TextToSpeech.LANG_AVAILABLE

                if (ttsReady) {
                    statusText.text = "JARVIS hazır."
                } else {
                    statusText.text = "Türkçe ses paketi bulunamadı."
                }

            } else {
                statusText.text = "Ses motoru başlatılamadı."
            }
        }
    }

    private fun initializeSpeechRecognition() {

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            statusText.text = "Konuşma tanıma servisi bulunamadı."
            return
        }

        speechRecognizer =
            SpeechRecognizer.createSpeechRecognizer(this)

        setupSpeechRecognizer()
    }

    private fun setupSpeechRecognizer() {

        speechRecognizer?.setRecognitionListener(
            object : RecognitionListener {

                override fun onReadyForSpeech(params: Bundle?) {
                    statusText.text = "Seni dinliyorum..."
                }

                override fun onBeginningOfSpeech() {
                    statusText.text = "Konuşmanı algılıyorum..."
                }

                override fun onRmsChanged(rmsdB: Float) {}

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    statusText.text = "Komut işleniyor..."
                }

                override fun onError(error: Int) {
                    statusText.text =
                        "Ses algılanamadı. Hata kodu: $error"
                }

                override fun onResults(results: Bundle?) {

                    val matches = results?.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION
                    )

                    val spokenText = matches?.firstOrNull()

                    if (spokenText != null) {

                        resultText.text = spokenText

                        if (!handleAppCommand(spokenText)) {
                            askGemini(spokenText)
                        }

                    } else {
                        statusText.text = "Konuşma anlaşılamadı."
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {}

                override fun onEvent(eventType: Int, params: Bundle?) {}
            }
        )
    }

    private fun handleAppCommand(command: String): Boolean {

        val text = command.lowercase(Locale("tr", "TR"))

        val selectedApp = appList
            .sortedByDescending { it.first.length }
            .firstOrNull { text.contains(it.first) }
            ?: return false

        val packageName = selectedApp.second
        val appName = selectedApp.third

        val launchIntent =
            packageManager.getLaunchIntentForPackage(packageName)

        if (launchIntent == null) {
            statusText.text = "$appName bulunamadı."
            speak("$appName telefonunda bulunamadı.")
            return true
        }

        return try {

            startActivity(launchIntent)

            statusText.text = "$appName açılıyor."
            speak("$appName açılıyor.")

            true

        } catch (e: Exception) {

            statusText.text = "Uygulama açılamadı."
            speak("Uygulamayı açamadım.")

            Log.e("Jarvis", "Uygulama açma hatası", e)

            true
        }
    }

    private fun speak(message: String) {

        if (ttsReady) {
            textToSpeech?.speak(
                message,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "jarvis_command"
            )
        }
    }

    // Hafızalı Gemini sohbet sistemi
    private fun askGemini(question: String) {

        if (!firebaseReady) {
            statusText.text = "Firebase bağlantısı hazır değil."
            return
        }

        statusText.text = "JARVIS düşünüyor..."

        aiScope.launch {

            try {

                val historyText = conversationHistory
                    .takeLast(10)
                    .joinToString("\n") { conversation ->

                        """
                        Kullanıcı: ${conversation.first}
                        Jarvis: ${conversation.second}
                        """.trimIndent()
                    }

                val prompt = """
                    Sen JARVIS adlı gelişmiş bir kişisel asistansın.

                    Kurallar:
                    - Kullanıcıyla Türkçe konuş.
                    - Doğal, akıcı ve anlaşılır cevaplar ver.
                    - Önceki konuşmaları dikkate al.
                    - Kullanıcının devam sorularını önceki bağlama göre anla.
                    - Gereksiz uzun cevaplar verme.
                    - Bilmediğin konularda uydurma bilgi verme.
                    - Kendini bir yapay zekâ asistanı olarak tanıt.

                    ÖNCEKİ KONUŞMALAR:
                    ${if (historyText.isBlank()) "Henüz önceki konuşma yok." else historyText}

                    YENİ KULLANICI MESAJI:
                    $question

                    Şimdi kullanıcıya cevap ver.
                """.trimIndent()

                var reply: String? = null

                for (attempt in 1..3) {

                    try {

                        val response = model.generateContent(prompt)

                        reply = response.text
                            ?.trim()
                            ?.takeIf { it.isNotEmpty() }
                            ?: "Şu anda cevap üretemedim."

                        break

                    } catch (e: Exception) {

                        val errorMessage =
                            (e.message ?: e.toString()).lowercase()

                        val temporaryError =
                            listOf(
                                "overloaded",
                                "503",
                                "429",
                                "unavailable",
                                "resource_exhausted"
                            ).any { errorMessage.contains(it) }

                        if (!temporaryError || attempt == 3) {
                            throw e
                        }

                        statusText.text =
                            "Gemini yoğun. Tekrar deneniyor ($attempt/3)..."

                        delay(1500L * attempt)
                    }
                }

                val finalReply =
                    reply ?: "Cevap alınamadı."

                // Konuşmayı hafızaya ekle
                conversationHistory.add(
                    Pair(question, finalReply)
                )

                // Son 10 konuşmayı sakla
                while (conversationHistory.size > 10) {
                    conversationHistory.removeAt(0)
                }

                saveConversationHistory()

                resultText.text = finalReply
                statusText.text = "JARVIS cevap verdi."

                speak(finalReply)

            } catch (e: Exception) {

                val errorMessage =
                    (e.message ?: e.toString()).lowercase()

                if (errorMessage.contains("overloaded") ||
                    errorMessage.contains("503") ||
                    errorMessage.contains("unavailable")
                ) {
                    statusText.text = "Gemini sunucusu yoğun."
                    resultText.text =
                        "Şu anda sunucuya ulaşılamıyor. Daha sonra tekrar dene."
                } else {
                    statusText.text = "Gemini bağlantı hatası."
                    resultText.text = e.toString()
                }

                Log.e("Jarvis", "Gemini bağlantı hatası", e)
            }
        }
    }

    private fun startListening() {

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {

            requestPermissions(
                arrayOf(Manifest.permission.RECORD_AUDIO),
                microphoneRequestCode
            )

            return
        }

        val intent = Intent(
            RecognizerIntent.ACTION_RECOGNIZE_SPEECH
        ).apply {

            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )

            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "tr-TR")
        }

        try {

            speechRecognizer?.startListening(intent)

        } catch (e: Exception) {

            statusText.text =
                "Dinleme başlatılamadı: ${e.localizedMessage}"
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {

        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        if (requestCode == microphoneRequestCode &&
            grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {

            startListening()

        } else if (requestCode == microphoneRequestCode) {

            statusText.text = "Mikrofon izni verilmedi."
        }
    }

    override fun onDestroy() {

        aiScope.cancel()

        speechRecognizer?.destroy()
        speechRecognizer = null

        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null

        super.onDestroy()
    }
}

