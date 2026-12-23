package dev.ujhhgtg.wekit.features.items.chat

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import dev.ujhhgtg.wekit.data.KvStore.prefOption
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.data
import dev.ujhhgtg.wekit.dexkit.dsl.dexClass
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.DropDownMenuWidget
import dev.ujhhgtg.wekit.ui.content.m3.DropdownOption
import dev.ujhhgtg.wekit.ui.content.m3.SegmentedColumn
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.reflection.int
import java.lang.reflect.Modifier

object RemoveCustomStickersLimit : ClickableFeature(), IResolveDex {

    override val technicalId = "解除单个表情数量上限"
    override val nameRes = R.string.feature_remove_custom_stickers_limit_name
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override val descriptionRes = R.string.feature_remove_custom_stickers_limit_description
    private var customLimit by prefOption("wuyu_custom_sticker_limit", Int.MAX_VALUE)

    private val methodGetCustomEmojiMaxSize by dexMethod {
        matcher {
            usingEqStrings("CustomEmojiMaxSize")
            returnType(int)
            paramCount(0)
            modifiers = Modifier.STATIC
        }
    }

    private val methodComputeEmojiStorageState by dexMethod {
        matcher {
            usingEqStrings("MicroMsg.EmojiStorageState", "normal_custom_size")
            returnType(Void.TYPE)
            paramCount(1)
        }
    }

    private val classMmkv by dexClass {
        matcher {
            usingEqStrings("MicroMsg.MultiProcessMMKV", "getMMKV name is illegal")
        }
    }

    private val methodGetMmkv by dexMethod {
        matcher {
            declaredClass(classMmkv.data.name)
            usingEqStrings("MicroMsg.MultiProcessMMKV", "getMMKV name is illegal")
        }
    }

    private val classCgiBack by dexClass {
        matcher {
            usingEqStrings("CgiBack{errType=")
        }
    }

    private val methodCreateCgiBack by dexMethod {
        matcher {
            declaredClass(classCgiBack.data.name)
            modifiers = Modifier.STATIC
            paramCount(6)
            returnType(classCgiBack.data.name)
        }
    }

    private val methodAddEmojiOnSceneEnd by dexMethod {
        matcher {
            usingEqStrings("CgiBackupEmojiOperate onResult: errType=")
        }
    }

    private val methodNetSceneBackupEmojiOperateOnGYNetEnd by dexMethod {
        matcher {
            usingEqStrings("MicroMsg.emoji.NetSceneBackupEmojiOperate", "errType:%d, errCode:%d")
            name = "onGYNetEnd"
        }
    }

    private val methodChattingUiEmoji by dexMethod {
        matcher {
            usingEqStrings("addToCustom. over max size.")
        }
    }

    private val methodConditionallyShowDialog by dexMethod()

    override fun resolveDex(dexKit: WuyuDexBridge) {
        // The same entry now calls a zero-argument storage getter instead of reading the key inline.
        val entries = dexKit.findMethod {
            matcher {
                declaredClass { usingEqStrings("uninstallEmoticon Failed to send net scene: ") }
                paramTypes("android.content.Context", "java.lang.String", "java.lang.String", "int", "int", "boolean")
                returnType = "boolean"
            }
        }
        methodConditionallyShowDialog.setDescriptor(entries.single { entry ->
            "custom_full" in entry.usingStrings || entry.invokes.any {
                it.paramCount == 0 && it.returnTypeName == "boolean" && "custom_full" in it.usingStrings
            }
        })
    }

    private fun putCustomFullFalseInMmkv() {
        val mmkv = methodGetMmkv.method.invoke(null, "emoji_stg", 2, null)!!
        val full = customLimit != Int.MAX_VALUE &&
            (mmkv.reflekt().invokeMethod("getInt", "normal_custom_size", 0) as Int) >= customLimit
        mmkv.reflekt().invokeMethod("putBoolean", "custom_full", full)
    }

    override fun onEnable() {
        methodGetCustomEmojiMaxSize.hookBefore {
            result = customLimit.coerceAtLeast(999)
        }

        methodCreateCgiBack.hookBefore {
            if (args[1] as? Int == -434) {
                args[0] = 0
                args[1] = 0
                args[2] = ""
            }
        }

        methodCreateCgiBack.hookAfter {
            val res = result ?: return@hookAfter
            @Suppress("UNCHECKED_CAST")
            (classCgiBack.clazz as Class<Any>).reflekt().fields {
                type = int
            }.forEach {
                if (it.get(res) == -434) {
                    it.set(res, 0)
                }
            }
        }

        methodAddEmojiOnSceneEnd.hookBefore {
            val resp = args[0] ?: return@hookBefore
            @Suppress("UNCHECKED_CAST")
            (classCgiBack.clazz as Class<Any>).reflekt().fields {
                type = int
            }.forEach {
                if (it.get(resp) == -434) {
                    it.set(resp, 0)
                }
            }
        }

        methodNetSceneBackupEmojiOperateOnGYNetEnd.hookBefore {
            if (args[2] as? Int == -434) {
                args[1] = 0
                args[2] = 0
            }
        }

        listOf(
            methodComputeEmojiStorageState,
            methodChattingUiEmoji,
            methodConditionallyShowDialog
        ).forEach {
            it.hookBefore {
                putCustomFullFalseInMmkv()
            }
            it.hookAfter {
                putCustomFullFalseInMmkv()
            }
        }
    }

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            var limit by remember { mutableIntStateOf(customLimit) }
            AlertDialogContent(
                title = { Text(stringResource(nameRes)) },
                text = {
                    SegmentedColumn {
                        item {
                            DropDownMenuWidget(
                                title = stringResource(R.string.wuyu_sticker_limit_title),
                                description = stringResource(R.string.wuyu_sticker_limit_description),
                                value = limit,
                                options = listOf(2000, 5000, 10000, Int.MAX_VALUE).map {
                                    DropdownOption(it, if (it == Int.MAX_VALUE)
                                        stringResource(R.string.wuyu_sticker_limit_unlimited) else it.toString())
                                },
                                onValueChange = { limit = it; customLimit = it },
                                iconPlaceholder = false,
                            )
                        }
                    }
                },
                dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_close)) } },
            )
        }
    }
}
