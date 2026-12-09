package com.magiii.televipnext.obfuscate.auto;

import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.Configs.NativeMappingKeys;

import java.util.List;

/**
 * Resolves obfuscated client-native settings classes and config bindings for
 * Nagram, NagramXF, Nekogram, Momogram, Cherrygram, Forkgram, Telegraph, Mercurygram,
 * and Plus Messenger.
 */
final class ClientNativeSettingsResolver {

    private ClientNativeSettingsResolver() {}

    private static boolean hasNativeSettingsMappings(ClientManager.Client client) {
        switch (client) {
            case Nagram:
            case NagramXF:
            case Nekogram:
            case Momogram:
            case Cherrygram:
            case Telegraph:
            case forkgram:
            case forkgramBeta:
            case ForkgramClassic:
            case Mercurygram:
            case TelegramPlus:
                return true;
            default:
                return false;
        }
    }

    static void resolveClientNativeSettings(MappingContext ctx, DexScanner scanner, String baseFragmentDesc) {
        if (baseFragmentDesc == null) return;
        ClientManager.Client current = ClientManager.getCurrent();
        if (current != null && !hasNativeSettingsMappings(current)) {
            return;
        }

        // 1. Nagram / NagramXF (tw.nekomimi.nekogram.settings.*)
        if (current == null
                || current == ClientManager.Client.Nagram
                || current == ClientManager.Client.NagramXF) {
            String nekoPkg = "Ltw/nekomimi/nekogram/settings/";
            String baseNekoXDesc = "Ltw/nekomimi/nekogram/settings/BaseNekoXSettingsActivity;";
            if (!MappingContext.hasClass(scanner, baseNekoXDesc)) {
                baseNekoXDesc = scanner.findClassByPredicate(nekoPkg, baseFragmentDesc, (desc, fields, methods) -> {
                    boolean hasHashMap = false;
                    for (DexScanner.FieldInfo f : fields) {
                        if (!f.isStatic && "Ljava/util/HashMap;".equals(f.typeDesc)) {
                            hasHashMap = true;
                            break;
                        }
                    }
                    return hasHashMap && findNekoScrollToRowMethod(scanner, desc, methods) != null;
                });
            }
            if (baseNekoXDesc != null) {
                ctx.addClass("tw.nekomimi.nekogram.settings.BaseNekoXSettingsActivity", baseNekoXDesc);
                List<DexScanner.MethodInfo> baseMethods = scanner.getMethods(baseNekoXDesc);
                String scrollToRow = null;
                for (DexScanner.MethodInfo m : baseMethods) {
                    if (!m.isStatic && "scrollToRow".equals(m.name) && "V".equals(m.returnDesc)
                            && isStringRunnablePair(m.paramDescs)) {
                        scrollToRow = m.name;
                        break;
                    }
                }
                if (scrollToRow == null) {
                    scrollToRow = scanner.findSingleMethod(baseNekoXDesc, false, "V",
                            "Ljava/lang/String;", "Ljava/lang/Runnable;");
                }
                if (scrollToRow == null) {
                    scrollToRow = scanner.findSingleMethod(baseNekoXDesc, false, "V",
                            "Ljava/lang/Runnable;", "Ljava/lang/String;");
                }
                ctx.addMethod("BaseNekoXSettingsActivity", "scrollToRow", scrollToRow);

                String nekoGeneral = "Ltw/nekomimi/nekogram/settings/NekoGeneralSettingsActivity;";
                if (!MappingContext.hasClass(scanner, nekoGeneral)) {
                    nekoGeneral = scanner.findClassByStrings(nekoPkg, baseNekoXDesc, "4.8K -> 4777", "DialogsSettings");
                }
                ctx.addClass("tw.nekomimi.nekogram.settings.NekoGeneralSettingsActivity", nekoGeneral);

                String nekoChat = "Ltw/nekomimi/nekogram/settings/NekoChatSettingsActivity;";
                if (!MappingContext.hasClass(scanner, nekoChat)) {
                    nekoChat = scanner.findClassByStrings(nekoPkg, baseNekoXDesc, "StickerSize", "DoubleTapAction", "MessageMenu");
                }
                ctx.addClass("tw.nekomimi.nekogram.settings.NekoChatSettingsActivity", nekoChat);

                String nekoExp = "Ltw/nekomimi/nekogram/settings/NekoExperimentalSettingsActivity;";
                if (!MappingContext.hasClass(scanner, nekoExp)) {
                    nekoExp = scanner.findClassByStrings(nekoPkg, baseNekoXDesc, "Experiment", "GhostMode", "SensitiveDisableFiltering");
                }
                ctx.addClass("tw.nekomimi.nekogram.settings.NekoExperimentalSettingsActivity", nekoExp);

                String ghostAct = "Ltw/nekomimi/nekogram/settings/GhostModeActivity;";
                if (!MappingContext.hasClass(scanner, ghostAct)) {
                    String cand = scanner.findClassByStrings(nekoPkg, null,
                            "sendReadMessagePackets", "sendOnlinePackets", "sendUploadProgress");
                    if (cand != null && scanner.isSubclassOf(cand, baseFragmentDesc)) {
                        ghostAct = cand;
                    } else {
                        ghostAct = null;
                    }
                }
                ctx.addClass("tw.nekomimi.nekogram.settings.GhostModeActivity", ghostAct);

                String naConfigDesc = "Lxyz/nextalone/nagram/NaConfig;";
                if (!MappingContext.hasClass(scanner, naConfigDesc)) {
                    naConfigDesc = scanner.findClassByStrings(null, null, "ShowHiddenFeature", "DisableStories");
                }
                ctx.addClass("xyz.nextalone.nagram.NaConfig", naConfigDesc);

                resolveNekoConfigItem(ctx, scanner);
            }
        }

        if (current == null || current == ClientManager.Client.Momogram) {
            resolveMomogramNativeConfigs(ctx, scanner);
        }
        if (current == null || current == ClientManager.Client.Cherrygram) {
            resolveCherrygramNativeConfigs(ctx, scanner);
        }
        if (current == null || current == ClientManager.Client.Telegraph) {
            resolveTelegraphNativeConfigs(ctx, scanner);
        }
        if (current == null
                || current == ClientManager.Client.Nekogram
                || current == ClientManager.Client.NagramXF) {
            resolveNekogramNativeConfigs(ctx, scanner);
        }

        // 4. Forkgram / Forkgram Beta / Forkgram Classic
        if (current == null || ClientManager.isForkgramFamily(current)) {
            String forkSettingsDesc = MappingContext.findClassByStringsWithFallback(
                    scanner, "Lorg/telegram/ui/", baseFragmentDesc,
                    "hideSensitivePhone", "formatWithSeconds", "updateForkCheckInterval");
            ctx.addClass("org.forkgram.messenger.ForkSettingsActivity", forkSettingsDesc);
        }

        if (current == null || current == ClientManager.Client.Mercurygram) {
            resolveMercurygramNativeConfigs(ctx, scanner);
        }
        if (current == null || current == ClientManager.Client.TelegramPlus) {
            resolvePlusNativeConfigs(ctx, scanner, baseFragmentDesc);
        }
    }

    private static boolean isStringRunnablePair(String[] paramDescs) {
        if (paramDescs.length != 2) return false;
        return ("Ljava/lang/String;".equals(paramDescs[0]) && "Ljava/lang/Runnable;".equals(paramDescs[1]))
                || ("Ljava/lang/Runnable;".equals(paramDescs[0]) && "Ljava/lang/String;".equals(paramDescs[1]));
    }

    private static String findNekoScrollToRowMethod(
            DexScanner scanner, String classDesc, List<DexScanner.MethodInfo> methods) {
        for (DexScanner.MethodInfo m : methods) {
            if (m.isStatic || !"V".equals(m.returnDesc) || !isStringRunnablePair(m.paramDescs)) {
                continue;
            }
            boolean callsParseInt = false;
            boolean callsMapGet = false;
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    classDesc, m.name, m.paramDescs, null)) {
                if ("Ljava/lang/Integer;".equals(ref.ownerDesc) && "parseInt".equals(ref.name)) {
                    callsParseInt = true;
                } else if (("Ljava/util/HashMap;".equals(ref.ownerDesc)
                        || "Ljava/util/AbstractMap;".equals(ref.ownerDesc))
                        && "get".equals(ref.name)) {
                    callsMapGet = true;
                }
            }
            if (callsParseInt && callsMapGet) {
                return m.name;
            }
        }
        return null;
    }

    private static void resolveNekoConfigItem(MappingContext ctx, DexScanner scanner) {
        String nekoConfigDesc = "Ltw/nekomimi/nekogram/NekoConfig;";
        if (!MappingContext.hasClass(scanner, nekoConfigDesc)) {
            nekoConfigDesc = scanner.findClassByStrings(null, null, "HidePhone", "NekoConfigMigrate");
        }
        if (nekoConfigDesc == null) return;
        ctx.addClass("tw.nekomimi.nekogram.NekoConfig", nekoConfigDesc);

        resolveConfigItemMethods(ctx, scanner, nekoConfigDesc, "HidePhone");

        resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.NAGRAM_SEND_READ_MESSAGE_PACKETS,
                nekoConfigDesc, "sendReadMessagePackets");
        resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.NAGRAM_SEND_ONLINE_PACKETS,
                nekoConfigDesc, "sendOnlinePackets");
        resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.NAGRAM_SEND_UPLOAD_PROGRESS,
                nekoConfigDesc, "sendUploadProgress");
        resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.NAGRAM_SEND_READ_STORY_PACKETS,
                nekoConfigDesc, "sendReadStoryPackets");
        resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.NAGRAM_MARK_READ_AFTER_SEND,
                nekoConfigDesc, "markReadAfterSend");
    }

    private static void resolveMomogramNativeConfigs(MappingContext ctx, DexScanner scanner) {
        String momoConfigDesc = "Lmoe/hx030/momogram/MomoConfig;";
        if (!MappingContext.hasClass(scanner, momoConfigDesc)) {
            return;
        }
        if (!resolveConfigItemMethods(ctx, scanner, momoConfigDesc, "HidePhone")) {
            resolveConfigItemMethods(ctx, scanner, momoConfigDesc, "DisableStories");
        }
    }

    private static boolean resolveConfigItemMethods(
            MappingContext ctx, DexScanner scanner, String configClassDesc, String anchorKey) {
        DexScanner.FieldInfo itemField = scanner.findStaticFieldWrittenAfterString(
                configClassDesc, "<clinit>", new String[0],
                anchorKey, configClassDesc, null, 12);
        if (itemField == null || itemField.typeDesc == null || !itemField.typeDesc.startsWith("L")) {
            return false;
        }
        String configItemDesc = itemField.typeDesc;

        String boolMethod = null;
        String uniqueBool = null;
        boolean multipleBool = false;
        String setBoolMethod = null;
        String uniqueVoidBool = null;
        boolean multipleVoidBool = false;

        for (DexScanner.MethodInfo m : scanner.getMethods(configItemDesc)) {
            if (m.isStatic) continue;
            if ("Z".equals(m.returnDesc) && m.paramDescs.length == 0) {
                if ("Bool".equals(m.name)) {
                    boolMethod = m.name;
                } else if (scanner.getWrittenFieldsInMethod(
                        configItemDesc, m.name, m.paramDescs, configItemDesc).isEmpty()) {
                    boolean callsBooleanValue = false;
                    for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                            configItemDesc, m.name, m.paramDescs, "Ljava/lang/Boolean;")) {
                        if ("booleanValue".equals(ref.name)) {
                            callsBooleanValue = true;
                            break;
                        }
                    }
                    if (callsBooleanValue) {
                        if (uniqueBool == null) {
                            uniqueBool = m.name;
                        } else if (!uniqueBool.equals(m.name)) {
                            multipleBool = true;
                        }
                    }
                }
            } else if ("V".equals(m.returnDesc) && m.paramDescs.length == 1 && "Z".equals(m.paramDescs[0])) {
                if ("setConfigBool".equals(m.name)) {
                    setBoolMethod = m.name;
                } else {
                    if (uniqueVoidBool == null) {
                        uniqueVoidBool = m.name;
                    } else if (!uniqueVoidBool.equals(m.name)) {
                        multipleVoidBool = true;
                    }
                }
            }
        }
        if (boolMethod == null && !multipleBool) {
            boolMethod = uniqueBool;
        }
        if (setBoolMethod == null && !multipleVoidBool) {
            setBoolMethod = uniqueVoidBool;
        }
        if (boolMethod != null) {
            ctx.addMethod(NativeMappingKeys.NEKO_CONFIG_ITEM, "Bool", boolMethod);
        }
        if (setBoolMethod != null) {
            ctx.addMethod(NativeMappingKeys.NEKO_CONFIG_ITEM, "setConfigBool", setBoolMethod);
        }
        return boolMethod != null || setBoolMethod != null;
    }

    private static void resolveCherrygramNativeConfigs(MappingContext ctx, DexScanner scanner) {
        if (!MappingContext.hasClass(scanner,
                "Luz/unnarsx/cherrygram/preferences/MessagesAndProfilesPreferencesEntry;")) {
            return;
        }
        resolveCherrygramBoolDelegate(
                ctx, scanner, NativeMappingKeys.CG_HIDE_PHONE,
                "CP_ProfileHidePhoneNumber", "getProfileHidePhoneNumber()Z");
        resolveCherrygramBoolDelegate(
                ctx, scanner, NativeMappingKeys.CG_SHOW_ID_DC,
                "AP_ShowID_DC_new", "getShowIDDC()Z");
        resolveCherrygramBoolDelegate(
                ctx, scanner, NativeMappingKeys.CG_SHOW_SECONDS,
                "CP_ShowSeconds", "getShowSeconds()Z");
        resolveCherrygramBoolDelegate(
                ctx, scanner, NativeMappingKeys.CG_HIDE_STORIES,
                "CP_HideStories", "getHideStories()Z");
        resolveCherrygramBoolDelegate(
                ctx, scanner, NativeMappingKeys.CG_UPLOAD_SPEED,
                "EP_UploadSpeedBoost", "getUploadSpeedBoost()Z");
        resolveCherrygramBoolDelegate(
                ctx, scanner, NativeMappingKeys.CG_DISABLE_SWIPE_TO_NEXT,
                "CP_DisableSwipeToNext", "getDisableSwipeToNext()Z");
    }

    private static void resolveTelegraphNativeConfigs(MappingContext ctx, DexScanner scanner) {
        String tgCfgDesc = scanner.findClassByStrings(
                "Lorg/telegram/messenger/", null, "scratch_number", "telegraph");
        if (tgCfgDesc == null) return;
        resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.TG_SCRATCH_NUMBER,
                tgCfgDesc, "scratch_number");
        resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.TG_TIME_WITH_SECONDS,
                tgCfgDesc, "time_with_seconds");
        resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.TG_BOOST_UPLOAD_SPEED,
                tgCfgDesc, "boost_upload_speed");
        resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.TG_MAIN_PAGE_SHOW_DOWNLOADS,
                tgCfgDesc, "main_page_show_downloads");
        resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.TG_MAIN_PAGE_SHOW_STORIES,
                tgCfgDesc, "main_page_show_stories");
        resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.TG_SHOW_SHORT_MEMBER,
                tgCfgDesc, "show_short_member");
        resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.TG_JUMP_NEXT_CHANNEL,
                tgCfgDesc, "chat_jump_next_channel");
    }

    private static void resolveNekogramNativeConfigs(MappingContext ctx, DexScanner scanner) {
        String baseNekoDesc = "Ltw/nekomimi/nekogram/settings/BaseNekoSettingsActivity;";
        if (!MappingContext.hasClass(scanner, baseNekoDesc)) {
            return;
        }
        ctx.addClass("tw.nekomimi.nekogram.settings.BaseNekoSettingsActivity", baseNekoDesc);
        String nekoScroll = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(baseNekoDesc)) {
            if (!m.isStatic && "scrollToRow".equals(m.name) && "V".equals(m.returnDesc)
                    && m.paramDescs.length == 2 && "Ljava/lang/String;".equals(m.paramDescs[0])) {
                nekoScroll = m.name;
                break;
            }
        }
        if (nekoScroll == null) {
            String unique = null;
            boolean ambiguous = false;
            for (DexScanner.MethodInfo m : scanner.getMethods(baseNekoDesc)) {
                if (m.isStatic || m.name.startsWith("<") || m.name.startsWith("lambda$")) continue;
                if ("V".equals(m.returnDesc) && m.paramDescs.length == 2
                        && "Ljava/lang/String;".equals(m.paramDescs[0])) {
                    if (unique != null && !unique.equals(m.name)) {
                        ambiguous = true;
                        break;
                    }
                    unique = m.name;
                }
            }
            if (!ambiguous) {
                nekoScroll = unique;
            }
        }
        ctx.addMethod("BaseNekoSettingsActivity", "scrollToRow", nekoScroll);

        String nekoCfgDesc = scanner.findClassByStrings(
                null, null, "nekoconfig", "formatTimeWithSeconds", "hideStories");
        if (nekoCfgDesc != null) {
            resolveStaticIntCache(ctx, scanner, NativeMappingKeys.NEKO_ID_TYPE,
                    nekoCfgDesc, "idType");
            resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.NEKO_FORMAT_TIME_WITH_SECONDS,
                    nekoCfgDesc, "formatTimeWithSeconds");
            resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.NEKO_DISABLE_NUMBER_ROUNDING,
                    nekoCfgDesc, "disableNumberRounding");
            resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.NEKO_HIDE_STORIES,
                    nekoCfgDesc, "hideStories");
            resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.NEKO_IGNORE_CONTENT_RESTRICTION,
                    nekoCfgDesc, "ignoreContentRestriction");
            resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.NEKO_DISABLE_JUMP_TO_NEXT_CHANNEL,
                    nekoCfgDesc, "disableJumpToNextChannel");
        }
    }

    private static void resolveMercurygramNativeConfigs(
            MappingContext ctx, DexScanner scanner) {
        String mercuryMainDesc = "Lit/belloworld/mercurygram/ui/MercurygramSettingsActivity;";
        if (!MappingContext.hasClass(scanner, mercuryMainDesc)) {
            return;
        }
        String universalFragDesc = scanner.getSuperClass(mercuryMainDesc);
        String mercuryDebugDesc = null;
        if (universalFragDesc != null && !"Ljava/lang/Object;".equals(universalFragDesc)) {
            mercuryDebugDesc = MappingContext.findClassByStringsWithFallback(
                    scanner, "Lorg/telegram/ui/", universalFragDesc,
                    "Remove Ads & Proxy Sponsor", "Disable Secure Flags", "Make Memory Dump");
        }
        ctx.addClass("it.belloworld.mercurygram.DebugSettingsActivity", mercuryDebugDesc);

        String mgCfgDesc = MappingContext.findClassByStringsWithFallback(
                scanner, "Lorg/telegram/messenger/", null, "mg_disableAutoUpdate", "mg_removeAdsAndProxySponsor");
        if (mgCfgDesc != null) {
            resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.MG_DISABLE_AUTO_UPDATE,
                    mgCfgDesc, "mg_disableAutoUpdate");
            resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.MG_REMOVE_ADS_AND_PROXY_SPONSOR,
                    mgCfgDesc, "mg_removeAdsAndProxySponsor");
        }
    }

    private static void resolvePlusNativeConfigs(
            MappingContext ctx, DexScanner scanner, String baseFragmentDesc) {
        String plusCfgDesc = scanner.findClassByStrings(
                null, null, "plusconfig", "showIdInProfile");
        if (plusCfgDesc != null) {
            resolveStaticBoolCache(ctx, scanner, NativeMappingKeys.PLUS_SHOW_ID_IN_PROFILE,
                    plusCfgDesc, "showIdInProfile");
        }
        String plusSettingsDesc = scanner.findClassByStrings(
                null, baseFragmentDesc, "showIdInProfile", "plusShowPrefix");
        ctx.addClass("org.telegram.plus.PlusSettingsActivity", plusSettingsDesc);
    }

    private static void resolveCherrygramBoolDelegate(
            MappingContext ctx,
            DexScanner scanner,
            String mappingKey,
            String prefKey,
            String getterHint) {
        String cfgDesc = scanner.findClassByStrings(null, null, prefKey, getterHint);
        if (cfgDesc == null) return;

        DexScanner.FieldInfo delegateField = scanner.findStaticFieldWrittenAfterString(
                cfgDesc, "<clinit>", new String[0], prefKey, cfgDesc, null, 12);
        if (delegateField == null) return;

        String exactGetterName = (getterHint != null && getterHint.endsWith("()Z"))
                ? getterHint.substring(0, getterHint.length() - 3)
                : null;
        String exactGetter = null;
        String uniqueGetter = null;
        boolean ambiguousGetter = false;
        String uniqueSetter = null;
        boolean ambiguousSetter = false;

        for (DexScanner.MethodInfo m : scanner.getMethods(cfgDesc)) {
            if (m.isStatic) continue;
            boolean readsDelegate = false;
            for (DexScanner.FieldInfo rf : scanner.getReadStaticFieldsInMethod(
                    cfgDesc, m.name, m.paramDescs, cfgDesc)) {
                if (delegateField.name.equals(rf.name)) {
                    readsDelegate = true;
                    break;
                }
            }
            if (!readsDelegate) continue;
            if ("Z".equals(m.returnDesc) && m.paramDescs.length == 0) {
                if (exactGetterName != null && exactGetterName.equals(m.name)) {
                    exactGetter = m.name;
                }
                if (uniqueGetter == null) {
                    uniqueGetter = m.name;
                } else if (!uniqueGetter.equals(m.name)) {
                    ambiguousGetter = true;
                }
            } else if ("V".equals(m.returnDesc) && m.paramDescs.length == 1 && "Z".equals(m.paramDescs[0])) {
                if (uniqueSetter == null) {
                    uniqueSetter = m.name;
                } else if (!uniqueSetter.equals(m.name)) {
                    ambiguousSetter = true;
                }
            }
        }
        String getter = exactGetter != null ? exactGetter : (ambiguousGetter ? null : uniqueGetter);
        String setter = ambiguousSetter ? null : uniqueSetter;
        if (getter != null && setter != null) {
            ctx.addClass(mappingKey, cfgDesc);
            ctx.addMethod(mappingKey, "get", getter);
            ctx.addMethod(mappingKey, "set", setter);
        }
    }

    private static void resolveStaticBoolCache(
            MappingContext ctx,
            DexScanner scanner,
            String mappingKey,
            String cfgDesc,
            String prefKey) {
        resolveStaticCache(ctx, scanner, mappingKey, cfgDesc, prefKey, "Z");
    }

    private static void resolveStaticIntCache(
            MappingContext ctx,
            DexScanner scanner,
            String mappingKey,
            String cfgDesc,
            String prefKey) {
        resolveStaticCache(ctx, scanner, mappingKey, cfgDesc, prefKey, "I");
    }

    private static void resolveStaticCache(
            MappingContext ctx,
            DexScanner scanner,
            String mappingKey,
            String cfgDesc,
            String prefKey,
            String fieldTypeDesc) {
        if (cfgDesc == null) return;
        for (DexScanner.MethodInfo m : scanner.getMethods(cfgDesc)) {
            if (!m.usesString(prefKey)) continue;
            DexScanner.FieldInfo fi = scanner.findStaticFieldWrittenAfterString(
                    cfgDesc, m.name, m.paramDescs, prefKey, cfgDesc, fieldTypeDesc, 8);
            if (fi != null) {
                ctx.addClass(mappingKey, cfgDesc);
                ctx.addField(mappingKey, "field", fi.name);
                return;
            }
        }
    }

}
