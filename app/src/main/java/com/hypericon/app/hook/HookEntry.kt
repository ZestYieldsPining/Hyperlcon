package com.hypericon.app.hook

import com.highcapable.yukihookapi.annotation.xposed.InjectYukiHookWithXposed
import com.highcapable.yukihookapi.hook.factory.configs
import com.highcapable.yukihookapi.hook.factory.encase
import com.highcapable.yukihookapi.hook.xposed.proxy.IYukiHookXposedInit

/**
 * YukiHookAPI entry point for HyperIcon.
 *
 * Stage 0 stub only: debug logging is disabled by default per docs/SPEC.md §6.1,
 * and no com.miui.home classes or methods are hooked until docs/hook_targets.md is populated in Stage 3.
 */
@InjectYukiHookWithXposed
object HookEntry : IYukiHookXposedInit {

    private const val MIUI_HOME_PACKAGE = "com.miui.home"

    override fun onInit() = configs {
        debugLog {
            tag = "HyperIcon"
            isEnable = false
        }
    }

    override fun onHook() = encase {
        loadApp(name = MIUI_HOME_PACKAGE) {
            // Pending docs/hook_targets.md in Stage 3.
        }
    }
}
