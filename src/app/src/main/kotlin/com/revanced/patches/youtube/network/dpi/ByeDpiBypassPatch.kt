// Unofficial cxstx integration for RLX v2.6.0. See LICENSE and NOTICE.
package com.revanced.patches.youtube.network.dpi

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.*
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.misc.quic.disableQUICProtocolPatchYouTube
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

private const val ENGINE = "Lcom/revanced/patches/youtube/network/dpi/ByeDpiNative;"
private const val PREF = "com.revanced.patches.youtube.network.dpi.ByeDpiPreference"

internal fun registerPreference() {
    val group = checkNotNull(PreferenceScreen.SPONSORBLOCK.group)
    if (group.preferences.none { it.key == "cxstx_byedpi" }) group.addPreferences(
        NonInteractivePreference(key = "cxstx_byedpi", titleKey = null, summaryKey = null,
            layout = "@layout/preference_with_icon", tag = PREF, selectable = true)
    )
}

@Suppress("unused")
val byeDpiBypassPatch = patch(
    name = "ByeDPI",
    description = "Local engine for ARM64 and ARMv7. Settings: RLX / Integrations / ByeDPI.",
    default = true
) {
    compatibleWith(COMPATIBILITY_YOUTUBE)
    dependsOn(settingsPatch, disableQUICProtocolPatchYouTube)
    extendWith("extensions/cxstx-byedpi.mpe")
    execute {
        registerPreference()
        // The local SOCKS transport handles TCP only.
        val quic = mutableClassDefByOrNull("Lapp/morphe/extension/shared/patches/DisableQUICProtocolPatch;")
            ?.methods?.singleOrNull { it.name == "disableQUICProtocol" && it.returnType == "Z" && it.parameterTypes.size == 1 }
            ?: throw PatchException("ByeDPI: missing Cronet QUIC setting")
        quic.addInstructions(0, """
            invoke-static/range { p0 .. p0 }, $ENGINE->allowQuic(Z)Z
            move-result p0
        """.trimIndent())
        // Upstream releases cannot update this private build. Suppress the
        // startup dialog even if an older install saved the stable channel.
        mutableClassDefByOrNull("Lapp/rlx/extension/shared/RlxUpdateNotice;")
            ?.methods?.firstOrNull {
                it.name == "showNoticeIfNeeded" && it.returnType == "V" && it.implementation != null
            }?.addInstruction(0, "return-void")
        for (abi in listOf("arm64-v8a", "armeabi-v7a")) {
            val path = "assets/cxstx/byedpi/$abi/libbyedpi_hook.so"
            val lib = resourceFile(path, false)
            lib.parentFile.mkdirs()
            checkNotNull(object {}.javaClass.getResourceAsStream("/$path")) { "Missing $path" }.use { input ->
                lib.outputStream().use { input.copyTo(it) }
            }
        }
        var current: String? = "Lcom/google/android/apps/youtube/app/YouTubeTikTokRoot_Application;"
        var installed = false
        while (current != null && current != "Landroid/app/Application;") {
            val cls = classDefByOrNull(current) ?: break
            val method = cls.methods.firstOrNull { it.name == "onCreate" && it.parameterTypes.isEmpty() && it.returnType == "V" && it.implementation != null }
            if (method != null) {
                mutableClassDefBy(cls).methods.first { it.name == "onCreate" && it.parameterTypes.isEmpty() && it.returnType == "V" }
                    .addInstruction(0,"invoke-static/range { p0 .. p0 }, $ENGINE->start(Landroid/app/Application;)V")
                installed = true
                break
            }
            current = cls.superclass
        }
        if (!installed) throw PatchException("ByeDPI: unsupported YouTube Application class")
    }
}
