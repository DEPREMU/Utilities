package com.package.name.nativefunctions

import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.WritableMap
import com.package.name.backgroundservice.BackgroundServiceModule
import com.package.name.common.Logger as Log
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NativeFunctionsModule(reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext) {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val cryptoManager = FileCryptoManager()
    private val fileHelper = FileOperationsHelper()
    private val settingsHelper = SystemSettingsHelper()

    override fun getName() = "NativeFunctionsModule"

    override fun invalidate() {
        scope.cancel()
        super.invalidate()
    }

    @ReactMethod
    fun requestIgnoreBatteryOptimizations() {
        try {
            settingsHelper.requestIgnoreBatteryOptimizations(
                reactApplicationContext,
                reactApplicationContext.currentActivity,
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error requesting battery optimizations", e)
        }
    }

    @ReactMethod
    fun isIgnoringBatteryOptimizations(promise: Promise) {
        try {
            promise.resolve(settingsHelper.isIgnoringBatteryOptimizations(reactApplicationContext))
        } catch (e: Exception) {
            Log.e(TAG, "Error checking battery optimization", e)
            promise.reject(
                "E_CHECK_BATTERY_OPTIMIZATION",
                "Error checking battery optimization: ${e.message}",
                e,
            )
        }
    }

    @ReactMethod
    fun getFileMetadata(uriString: String, promise: Promise) {
        try {
            val metadata = fileHelper.getFileMetadata(reactApplicationContext, uriString)
            val result: WritableMap = Arguments.createMap().apply {
                if (metadata.fileName != null) {
                    putString("fileName", metadata.fileName)
                } else {
                    putNull("fileName")
                }

                if (metadata.mimeType != null) {
                    putString("mimeType", metadata.mimeType)
                } else {
                    putNull("mimeType")
                }

                putString("scheme", metadata.scheme)
            }
            promise.resolve(result)
        } catch (e: IllegalArgumentException) {
            promise.reject("E_UNSUPPORTED_URI", e.message, e)
        } catch (e: Exception) {
            Log.e(TAG, "Error getting file metadata", e)
            promise.reject(
                "E_GET_FILE_METADATA",
                "Error getting file metadata: ${e.message}",
                e,
            )
        }
    }

    @ReactMethod
    fun checkOverlayPermission(promise: Promise) {
        try {
            promise.resolve(settingsHelper.checkOverlayPermission(reactApplicationContext))
        } catch (e: Exception) {
            Log.e(TAG, "Error checking overlay permission", e)
            promise.reject(
                "E_CHECK_PERMISSION",
                "Error checking overlay permission: ${e.message}",
                e,
            )
        }
    }

    @ReactMethod
    fun requestOverlayPermission(promise: Promise) {
        try {
            val result = settingsHelper.requestOverlayPermission(
                reactApplicationContext,
                reactApplicationContext.currentActivity,
            )
            promise.resolve(result)
        } catch (e: IllegalStateException) {
            promise.reject("E_REQUEST_PERMISSION", e.message, e)
        } catch (e: Exception) {
            Log.e(TAG, "Error opening overlay settings", e)
            promise.reject(
                "E_REQUEST_PERMISSION",
                "Error opening overlay settings: ${e.message}",
                e,
            )
        }
    }

    @ReactMethod
    fun requestDoNotDisturbPermission(promise: Promise) {
        try {
            val result = settingsHelper.requestDoNotDisturbPermission(
                reactApplicationContext,
                reactApplicationContext.currentActivity,
            )
            promise.resolve(result)
        } catch (e: IllegalStateException) {
            promise.reject("E_REQUEST_DND_PERMISSION", e.message, e)
        } catch (e: Exception) {
            Log.e(TAG, "Error requesting DND permission", e)
            promise.reject(
                "E_REQUEST_DND_PERMISSION",
                "Error requesting DND permission: ${e.message}",
                e,
            )
        }
    }

    @ReactMethod
    fun checkDoNotDisturbPermission(promise: Promise) {
        try {
            promise.resolve(settingsHelper.checkDoNotDisturbPermission(reactApplicationContext))
        } catch (e: IllegalStateException) {
            promise.reject("E_CHECK_DND_PERMISSION", e.message, e)
        } catch (e: Exception) {
            Log.e(TAG, "Error checking DND permission", e)
            promise.reject(
                "E_CHECK_DND_PERMISSION",
                "Error checking DND permission: ${e.message}",
                e,
            )
        }
    }

    @ReactMethod
    fun enableDoNotDisturb(promise: Promise) {
        try {
            val result = settingsHelper.setDoNotDisturbEnabled(
                reactApplicationContext,
                reactApplicationContext.currentActivity,
                enabled = true,
            )
            promise.resolve(result)
        } catch (e: IllegalStateException) {
            promise.reject("E_ENABLE_DND", e.message, e)
        } catch (e: Exception) {
            Log.e(TAG, "Error enabling DND", e)
            promise.reject("E_ENABLE_DND", "Error enabling DND: ${e.message}", e)
        }
    }

    @ReactMethod
    fun disableDoNotDisturb(promise: Promise) {
        try {
            val result = settingsHelper.setDoNotDisturbEnabled(
                reactApplicationContext,
                reactApplicationContext.currentActivity,
                enabled = false,
            )
            promise.resolve(result)
        } catch (e: IllegalStateException) {
            promise.reject("E_DISABLE_DND", e.message, e)
        } catch (e: Exception) {
            Log.e(TAG, "Error disabling DND", e)
            promise.reject("E_DISABLE_DND", "Error disabling DND: ${e.message}", e)
        }
    }

    @ReactMethod
    fun openApp(promise: Promise) {
        try {
            if (settingsHelper.openApp(reactApplicationContext)) {
                promise.resolve("APP_OPENED")
            } else {
                val errorMessage = "Could not get launch intent for package: ${reactApplicationContext.packageName}"
                Log.e(TAG, errorMessage)
                promise.reject("E_NO_LAUNCH_INTENT", errorMessage)
            }
        } catch (e: Exception) {
            val errorMessage = "Error opening app: ${e.message}"
            Log.e(TAG, errorMessage, e)
            promise.reject("E_OPEN_APP_ERROR", errorMessage, e)
        }
    }

    @ReactMethod
    fun minimizeApp() {
        settingsHelper.minimizeApp(
            reactApplicationContext,
            reactApplicationContext.currentActivity,
        )
    }

    @ReactMethod
    fun wasLaunchedFromService(promise: Promise) {
        promise.resolve(settingsHelper.wasLaunchedFromService(reactApplicationContext.currentActivity))
    }

    @ReactMethod
    fun requestAutoStartPermission(promise: Promise) {
        try {
            val opened = settingsHelper.requestAutoStartPermission(
                reactApplicationContext,
                reactApplicationContext.currentActivity,
            )
            if (opened) {
                promise.resolve("SETTINGS_OPENED")
            } else {
                promise.reject(
                    "E_REQUEST_AUTOSTART",
                    "No compatible autostart settings screen found on this device.",
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error requesting autostart permission", e)
            promise.reject(
                "E_REQUEST_AUTOSTART",
                "Error requesting autostart permission: ${e.message}",
                e,
            )
        }
    }

    @ReactMethod
    fun isDoNotDisturbEnabled(promise: Promise) {
        try {
            promise.resolve(settingsHelper.isDoNotDisturbEnabled(reactApplicationContext))
        } catch (e: IllegalStateException) {
            promise.reject("E_CHECK_DND_STATUS", e.message, e)
        } catch (e: Exception) {
            Log.e(TAG, "Error checking DND status", e)
            promise.reject(
                "E_CHECK_DND_STATUS",
                "Error checking DND status: ${e.message}",
                e,
            )
        }
    }

    @ReactMethod
    fun encryptFile(inputPath: String, outputPath: String, password: String, promise: Promise) {
        scope.launch {
            try {
                cryptoManager.encryptFile(
                    inputFile = File(inputPath),
                    outputFile = File(outputPath),
                    password = password,
                ) { progress ->
                    withContext(Dispatchers.Main) {
                        sendProgressEvent(EVENT_ENCRYPT_PROGRESS, progress, inputPath)
                    }
                }
                promise.resolve(true)
            } catch (e: CancellationException) {
                promise.reject("ENCRYPT_ERROR", "Encryption cancelled", e)
            } catch (e: Exception) {
                Log.e(TAG, "Error encrypting file", e)
                promise.reject("ENCRYPT_ERROR", e.localizedMessage ?: "Unknown encryption error", e)
            }
        }
    }

    @ReactMethod
    fun decryptFile(inputPath: String, outputPath: String, password: String, promise: Promise) {
        scope.launch {
            try {
                cryptoManager.decryptFile(
                    inputFile = File(inputPath),
                    outputFile = File(outputPath),
                    password = password,
                ) { progress ->
                    withContext(Dispatchers.Main) {
                        sendProgressEvent(EVENT_DECRYPT_PROGRESS, progress, inputPath)
                    }
                }
                promise.resolve(true)
            } catch (e: CancellationException) {
                promise.reject("DECRYPT_ERROR", "Decryption cancelled", e)
            } catch (e: Exception) {
                Log.e(TAG, "Error decrypting file", e)
                promise.reject("DECRYPT_ERROR", "Error decrypting: ${e.message}", e)
            }
        }
    }

    @ReactMethod
    fun checkPackageInstallPermission(promise: Promise) {
        try {
            promise.resolve(settingsHelper.checkPackageInstallPermission(reactApplicationContext))
        } catch (e: Exception) {
            Log.e(TAG, "Error checking package install permission", e)
            promise.reject("E_CHECK_INSTALL_PERMISSION", e.message, e)
        }
    }

    @ReactMethod
    fun requestPackageInstallPermission(promise: Promise) {
        try {
            val result = settingsHelper.requestPackageInstallPermission(
                reactApplicationContext,
                reactApplicationContext.currentActivity,
            )
            promise.resolve(result)
        } catch (e: IllegalStateException) {
            promise.reject("E_REQUEST_INSTALL_PERMISSION", e.message, e)
        } catch (e: Exception) {
            Log.e(TAG, "Error requesting package install permission", e)
            promise.reject("E_REQUEST_INSTALL_PERMISSION", e.message, e)
        }
    }

    @ReactMethod
    fun installPackage(filePath: String, promise: Promise) {
        try {
            val started = fileHelper.installPackage(reactApplicationContext, filePath) { intent ->
                settingsHelper.safeStartActivity(
                    reactApplicationContext,
                    reactApplicationContext.currentActivity,
                    intent,
                )
            }
            if (started) {
                promise.resolve(true)
            } else {
                promise.reject("E_INSTALL_FAILED", "No activity found to handle package installation.")
            }
        } catch (e: IllegalArgumentException) {
            promise.reject("E_INSTALL_FILE_NOT_FOUND", e.message, e)
        } catch (e: Exception) {
            Log.e(TAG, "Error installing package", e)
            promise.reject("E_INSTALL_FAILED", e.message, e)
        }
    }

    @ReactMethod
    fun viewDownloadedFile(sourcePath: String, promise: Promise) {
        scope.launch {
            try {
                val (finalFile, contentUri) = fileHelper.moveToDownloadsAndGetUri(
                    reactApplicationContext,
                    sourcePath,
                )
                withContext(Dispatchers.Main) {
                    val intents = fileHelper.buildViewDownloadIntents(
                        reactApplicationContext,
                        contentUri,
                    )
                    settingsHelper.startFirstAvailableIntent(
                        reactApplicationContext,
                        reactApplicationContext.currentActivity,
                        intents,
                    )
                    promise.resolve(finalFile.absolutePath)
                }
            } catch (e: CancellationException) {
                promise.reject("E_VIEW_FILE_ERROR", "Operation cancelled", e)
            } catch (e: IllegalArgumentException) {
                promise.reject("E_FILE_NOT_FOUND", e.message, e)
            } catch (e: Exception) {
                Log.e(TAG, "Error viewing downloaded file", e)
                promise.reject("E_VIEW_FILE_ERROR", e.message, e)
            }
        }
    }

    private fun sendProgressEvent(eventName: String, progress: Int, filePath: String) {
        try {
            val params = Arguments.createMap().apply {
                putInt("progress", progress)
                putString("filePath", filePath)
            }
            BackgroundServiceModule.sendEvent(eventName, params)
        } catch (e: Exception) {
            Log.e(TAG, "Error sending progress event", e)
        }
    }

    companion object {
        private const val TAG = "NativeFunctionsModule"
        private const val EVENT_ENCRYPT_PROGRESS = "FileEncryptionProgress"
        private const val EVENT_DECRYPT_PROGRESS = "FileDecryptionProgress"
    }
}
