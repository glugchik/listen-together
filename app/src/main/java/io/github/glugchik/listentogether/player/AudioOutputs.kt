package io.github.glugchik.listentogether.player

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Куда может идти звук. */
enum class OutputKind { PHONE, BLUETOOTH, WIRED, USB }

/** Устройство вывода звука: телефон, наушники, колонка. */
data class OutputDevice(val id: Int, val name: String, val kind: OutputKind)

/** Разбор устройств Android — отдельно, чтобы проверять тестами. */
object OutputDevices {
    // Типы AudioDeviceInfo (числа из Android; часть появилась в новых версиях, поэтому без ссылок на константы).
    private const val BUILTIN_SPEAKER = 2
    private const val WIRED_HEADSET = 3
    private const val WIRED_HEADPHONES = 4
    private const val BLUETOOTH_A2DP = 8
    private const val USB_DEVICE = 11
    private const val USB_ACCESSORY = 12
    private const val USB_HEADSET = 22
    private const val HEARING_AID = 23
    private const val BLE_HEADSET = 26
    private const val BLE_SPEAKER = 27

    /** null — это не место для музыки (динамик для звонков, служебные выходы и т. п.). */
    fun classify(id: Int, type: Int, productName: String?): OutputDevice? {
        val product = productName?.trim()?.take(40)?.filterNot { it.isISOControl() }?.takeIf { it.isNotEmpty() }
        return when (type) {
            BUILTIN_SPEAKER -> OutputDevice(id, "Этот телефон", OutputKind.PHONE)
            WIRED_HEADSET, WIRED_HEADPHONES -> OutputDevice(id, "Проводные наушники", OutputKind.WIRED)
            BLUETOOTH_A2DP, BLE_HEADSET, BLE_SPEAKER, HEARING_AID -> OutputDevice(id, product ?: "Bluetooth-устройство", OutputKind.BLUETOOTH)
            USB_HEADSET, USB_DEVICE, USB_ACCESSORY -> OutputDevice(id, product ?: "USB-аудио", OutputKind.USB)
            else -> null
        }
    }

    /** Порядок в списке и без повторов (одно Bluetooth-устройство Android может показать дважды). */
    fun tidy(list: List<OutputDevice>): List<OutputDevice> =
        list.distinctBy { it.kind to it.name }.sortedBy { if (it.kind == OutputKind.PHONE) 1 else 0 }

    /** Куда Android сам направит звук, если ничего не выбирать: Bluetooth → провод → USB → телефон. */
    fun automatic(list: List<OutputDevice>): OutputDevice? =
        list.minByOrNull { listOf(OutputKind.BLUETOOTH, OutputKind.WIRED, OutputKind.USB, OutputKind.PHONE).indexOf(it.kind) }
}

/**
 * Выбор, где играет музыка. Список берём у Android (разрешений не нужно), выбранное передаём плееру.
 * Выбранное устройство отключилось — возвращаемся к автоматическому выбору.
 */
class AudioOutputs(context: Context, private val applyToPlayer: (AudioDeviceInfo?) -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var infos = emptyMap<Int, AudioDeviceInfo>()

    private val _devices = MutableStateFlow<List<OutputDevice>>(emptyList())
    val devices: StateFlow<List<OutputDevice>> = _devices.asStateFlow()

    /** null — автоматически (как решит Android). */
    private val _selectedId = MutableStateFlow<Int?>(null)
    val selectedId: StateFlow<Int?> = _selectedId.asStateFlow()

    init {
        refresh()
        audio.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
        }, Handler(Looper.getMainLooper()))
    }

    private fun refresh() {
        val all = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.isSink }
        infos = all.associateBy { it.id }
        _devices.value = OutputDevices.tidy(all.mapNotNull { OutputDevices.classify(it.id, it.type, it.productName?.toString()) })
        val sel = _selectedId.value
        if (sel != null && _devices.value.none { it.id == sel }) select(null)
    }

    /** Где сейчас играет: выбранное или то, что выберет Android. */
    fun current(): OutputDevice? =
        _devices.value.firstOrNull { it.id == _selectedId.value } ?: OutputDevices.automatic(_devices.value)

    fun select(id: Int?) {
        val info = id?.let { infos[it] }
        _selectedId.value = info?.id
        applyToPlayer(info)
    }
}
