package com.tplink.camviewer.data.repository

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.tplink.camviewer.data.model.AspectRatioMode
import com.tplink.camviewer.data.model.CameraConfig
import com.tplink.camviewer.data.model.StreamQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class CameraRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("cam_viewer_prefs", Context.MODE_PRIVATE)
    private val keyAlias = "TapoCamKey"
    private val transformation = "AES/GCM/NoPadding"

    private val _cameras = MutableStateFlow<List<CameraConfig>>(emptyList())
    val cameras: StateFlow<List<CameraConfig>> = _cameras.asStateFlow()

    private val _activeCameraId = MutableStateFlow<String?>(null)
    val activeCameraId: StateFlow<String?> = _activeCameraId.asStateFlow()

    init {
        loadCameras()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!keyStore.containsAlias(keyAlias)) {
            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            val keyGenSpec = KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGenerator.init(keyGenSpec)
            keyGenerator.generateKey()
        }
        return (keyStore.getEntry(keyAlias, null) as KeyStore.SecretKeyEntry).secretKey
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(transformation)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encryptedBase64: String): String {
        val combined = Base64.decode(encryptedBase64, Base64.NO_WRAP)
        if (combined.size < 12) return ""
        val iv = ByteArray(12)
        System.arraycopy(combined, 0, iv, 0, 12)
        val encrypted = ByteArray(combined.size - 12)
        System.arraycopy(combined, 12, encrypted, 0, encrypted.size)

        val cipher = Cipher.getInstance(transformation)
        val spec = GCMParameterSpec(128, iv)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), spec)
        val decrypted = cipher.doFinal(encrypted)
        return String(decrypted, Charsets.UTF_8)
    }

    private fun loadCameras() {
        val encryptedData = prefs.getString("encrypted_cameras", null)
        val list = mutableListOf<CameraConfig>()

        if (!encryptedData.isNullOrBlank()) {
            try {
                val jsonStr = decrypt(encryptedData)
                val jsonArray = JSONArray(jsonStr)
                for (i in 0 until jsonArray.length()) {
                    val obj = jsonArray.getJSONObject(i)
                    list.add(
                        CameraConfig(
                            id = obj.optString("id"),
                            name = obj.optString("name", "Camera"),
                            ipAddress = obj.optString("ipAddress", "192.168.1.11"),
                            rtspPort = obj.optInt("rtspPort", 554),
                            stream1Path = obj.optString("stream1Path", "/stream1"),
                            stream2Path = obj.optString("stream2Path", "/stream2"),
                            username = obj.optString("username", ""),
                            password = obj.optString("password", ""),
                            quality = try {
                                StreamQuality.valueOf(obj.optString("quality", "MAIN"))
                            } catch (e: Exception) {
                                StreamQuality.MAIN
                            },
                            forceTcp = obj.optBoolean("forceTcp", true),
                            timeoutSeconds = obj.optInt("timeoutSeconds", 10),
                            aspectRatio = try {
                                AspectRatioMode.valueOf(obj.optString("aspectRatio", "FIT"))
                            } catch (e: Exception) {
                                AspectRatioMode.FIT
                            }
                        )
                    )
                }
            } catch (e: Exception) {
                // If corrupted or first run
            }
        }

        if (list.isEmpty()) {
            // Seed with detected TP-Link IP camera defaults
            val defaultCam = CameraConfig(
                name = "Living Room (Tapo)",
                ipAddress = "192.168.1.11",
                rtspPort = 554,
                stream1Path = "/stream1",
                stream2Path = "/stream2",
                username = "",
                password = "",
                quality = StreamQuality.MAIN,
                forceTcp = true
            )
            list.add(defaultCam)
            _cameras.value = list
            _activeCameraId.value = defaultCam.id
            saveToStorage(list, defaultCam.id)
        } else {
            _cameras.value = list
            val savedActiveId = prefs.getString("active_cam_id", list.first().id)
            _activeCameraId.value = if (list.any { it.id == savedActiveId }) savedActiveId else list.first().id
        }
    }

    private fun saveToStorage(list: List<CameraConfig>, activeId: String?) {
        try {
            val jsonArray = JSONArray()
            for (cam in list) {
                val obj = JSONObject().apply {
                    put("id", cam.id)
                    put("name", cam.name)
                    put("ipAddress", cam.ipAddress)
                    put("rtspPort", cam.rtspPort)
                    put("stream1Path", cam.stream1Path)
                    put("stream2Path", cam.stream2Path)
                    put("username", cam.username)
                    put("password", cam.password)
                    put("quality", cam.quality.name)
                    put("forceTcp", cam.forceTcp)
                    put("timeoutSeconds", cam.timeoutSeconds)
                    put("aspectRatio", cam.aspectRatio.name)
                }
                jsonArray.put(obj)
            }
            val encrypted = encrypt(jsonArray.toString())
            prefs.edit()
                .putString("encrypted_cameras", encrypted)
                .putString("active_cam_id", activeId)
                .apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun saveCamera(camera: CameraConfig) {
        val current = _cameras.value.toMutableList()
        val index = current.indexOfFirst { it.id == camera.id }
        if (index >= 0) {
            current[index] = camera
        } else {
            current.add(camera)
        }
        _cameras.value = current
        val activeId = _activeCameraId.value ?: camera.id
        saveToStorage(current, activeId)
    }

    fun deleteCamera(id: String) {
        val current = _cameras.value.toMutableList()
        current.removeAll { it.id == id }
        _cameras.value = current
        val newActiveId = if (_activeCameraId.value == id) {
            current.firstOrNull()?.id
        } else {
            _activeCameraId.value
        }
        _activeCameraId.value = newActiveId
        saveToStorage(current, newActiveId)
    }

    fun setActiveCameraId(id: String) {
        if (_cameras.value.any { it.id == id }) {
            _activeCameraId.value = id
            prefs.edit().putString("active_cam_id", id).apply()
        }
    }

    fun getActiveCamera(): CameraConfig? {
        val id = _activeCameraId.value ?: return _cameras.value.firstOrNull()
        return _cameras.value.firstOrNull { it.id == id } ?: _cameras.value.firstOrNull()
    }
}
