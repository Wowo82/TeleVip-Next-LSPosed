package com.magiii.televipnext.obfuscate.auto;

import com.magiii.televipnext.Class.ClassNames;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Resolves UI components: ActionBar, DialogsActivity, MainTabs, Theme, AlertDialog, Settings, Drawer, RecyclerView.
 */
final class UiMappingResolver {

    private UiMappingResolver() {}

    static void resolveChatPinnedMessageView(MappingContext ctx, DexScanner scanner, String chatActDesc) {
        String createPinnedName = null;
        String pinnedFieldName = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(chatActDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
            List<DexScanner.FieldInfo> writes = scanner.getWrittenFieldsInMethod(chatActDesc, m.name, new String[0], chatActDesc);
            boolean hasNumberTv = false;
            String frameField = null;
            for (DexScanner.FieldInfo wf : writes) {
                if ("Lorg/telegram/ui/Components/NumberTextView;".equals(wf.typeDesc)) {
                    hasNumberTv = true;
                } else if (frameField == null && scanner.isSubclassOf(wf.typeDesc, "Landroid/widget/FrameLayout;")) {
                    frameField = wf.name;
                }
            }
            if (hasNumberTv && frameField != null) {
                createPinnedName = m.name;
                pinnedFieldName = frameField;
                break;
            }
        }
        if (createPinnedName == null) return;

        ctx.addMethod("ChatActivity", "createPinnedMessageView", createPinnedName);
        ctx.addField("ChatActivity", "pinnedMessageView", pinnedFieldName);

        DexScanner.MethodInfo bestUpdate = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(chatActDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 2) continue;
            boolean matchSig = ("I".equals(m.paramDescs[0]) && "Z".equals(m.paramDescs[1]))
                    || ("Z".equals(m.paramDescs[0]) && "I".equals(m.paramDescs[1]));
            if (!matchSig) continue;
            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(chatActDesc, m.name, m.paramDescs, chatActDesc)) {
                if (pinnedFieldName.equals(rf.name)) {
                    if (bestUpdate == null || m.getInsnsSize() > bestUpdate.getInsnsSize()) {
                        bestUpdate = m;
                    }
                    break;
                }
            }
        }
        if (bestUpdate != null) {
            ctx.addMethod("ChatActivity", "updatePinnedMessageView", bestUpdate.name);
        }
    }

    static void resolveChatForwardPanelTargets(MappingContext ctx, DexScanner scanner, String chatActDesc) {
        if (chatActDesc == null) return;
        DexScanner.MethodInfo showPanel = findChatShowFieldPanelMethod(scanner, chatActDesc);
        if (showPanel == null || showPanel.dex == null || showPanel.codeOff == 0) return;

        DexScanner.DexPart dex = showPanel.dex;
        ByteBuffer buf = dex.buf;
        int insnsSize = showPanel.getInsnsSize();
        int insnsOff = showPanel.codeOff + 16;
        int ansStrIdx = dex.findStringIndex("answered_");
        if (ansStrIdx < 0) return;

        int k = 0;
        int afterAnsIdx = -1;
        String fieldPanelShownFld = null;
        while (k < insnsSize) {
            int op = buf.getShort(insnsOff + k * 2) & 0xFF;
            int w = DexScanner.insnWidth(buf, insnsOff, k, insnsSize);
            if ((op == 0x1a || op == 0x1b) && k + 1 < insnsSize) {
                int sIdx = op == 0x1a
                        ? (buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF)
                        : buf.getInt(insnsOff + (k + 1) * 2);
                if (sIdx == ansStrIdx) {
                    afterAnsIdx = k + w;
                    break;
                }
            } else if ((op == 0x59 || op == 0x5d || op == 0x5f) && k + 1 < insnsSize) {
                String[] f = readDexField(dex, buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF);
                if (f != null && chatActDesc.equals(f[0])
                        && ("I".equals(f[1]) || "B".equals(f[1]) || "S".equals(f[1]))) {
                    fieldPanelShownFld = f[2];
                }
            }
            k += w;
        }
        if (afterAnsIdx < 0) return;

        String previewParamsFld = null;
        String enterViewFld = null;
        String setForceSendM = null;
        String waitingFld = null;
        String hideTopViewM = null;
        String topViewWasVisibleFld = null;

        String lastEnterViewCandidate = null;
        DexScanner.MethodRef lastChatSelfCallBeforeForceSend = null;
        k = afterAnsIdx;
        int steps = 0;
        while (k < insnsSize && steps < 90) {
            int op = buf.getShort(insnsOff + k * 2) & 0xFF;
            int w = DexScanner.insnWidth(buf, insnsOff, k, insnsSize);
            if (op == 0x5b && k + 1 < insnsSize) {
                String[] f = readDexField(dex, buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF);
                if (setForceSendM == null && f != null && chatActDesc.equals(f[0])
                        && lastChatSelfCallBeforeForceSend != null
                        && !"Lorg/telegram/tgnet/TLRPC$WebPage;".equals(f[1])) {
                    previewParamsFld = f[2];
                }
            } else if (op == 0x54 && k + 1 < insnsSize) {
                String[] f = readDexField(dex, buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF);
                if (f != null && chatActDesc.equals(f[0])) {
                    lastEnterViewCandidate = f[2];
                }
            } else if (op == 0x55 && k + 1 < insnsSize) {
                String[] f = readDexField(dex, buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF);
                if (waitingFld == null && setForceSendM != null && f != null && chatActDesc.equals(f[0])) {
                    waitingFld = f[2];
                }
            } else if ((op == 0x59 || op == 0x5d || op == 0x5f) && k + 1 < insnsSize) {
                String[] f = readDexField(dex, buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF);
                if (topViewWasVisibleFld == null && hideTopViewM != null && f != null
                        && chatActDesc.equals(f[0])
                        && ("I".equals(f[1]) || "B".equals(f[1]) || "S".equals(f[1]))) {
                    topViewWasVisibleFld = f[2];
                }
            } else if ((op == 0x6e || op == 0x70 || op == 0x74 || op == 0x76) && k + 1 < insnsSize) {
                DexScanner.MethodRef ref = readDexMethod(dex, buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF);
                if (ref != null && "V".equals(ref.returnDesc)) {
                    if (setForceSendM == null && chatActDesc.equals(ref.ownerDesc) && ref.paramDescs.length >= 4) {
                        lastChatSelfCallBeforeForceSend = ref;
                    } else if (setForceSendM == null && !chatActDesc.equals(ref.ownerDesc)
                            && ref.paramDescs.length == 2
                            && "Z".equals(ref.paramDescs[0]) && "Z".equals(ref.paramDescs[1])) {
                        setForceSendM = ref.name;
                        enterViewFld = lastEnterViewCandidate;
                    } else if (hideTopViewM == null && waitingFld != null
                            && !chatActDesc.equals(ref.ownerDesc)
                            && ref.paramDescs.length == 1 && "Z".equals(ref.paramDescs[0])) {
                        hideTopViewM = ref.name;
                    }
                }
            }
            k += w;
            steps++;
        }

        if (previewParamsFld == null && lastChatSelfCallBeforeForceSend != null) {
            previewParamsFld = findPreviewParamsInForwardHelper(scanner, chatActDesc, lastChatSelfCallBeforeForceSend);
        }

        ctx.addMethod("ChatActivity", "showFieldPanel", showPanel.name);
        if (fieldPanelShownFld != null) ctx.addField("ChatActivity", "fieldPanelShown", fieldPanelShownFld);
        if (previewParamsFld != null) ctx.addField("ChatActivity", "messagePreviewParams", previewParamsFld);
        if (enterViewFld != null) ctx.addField("ChatActivity", "chatActivityEnterView", enterViewFld);
        if (waitingFld != null) ctx.addField("ChatActivity", "waitingForSendingMessageLoad", waitingFld);
        if (topViewWasVisibleFld != null) ctx.addField("ChatActivity", "topViewWasVisible", topViewWasVisibleFld);
        if (setForceSendM != null) ctx.addMethod("ChatActivityEnterView", "setForceShowSendButton", setForceSendM);
        if (hideTopViewM != null) ctx.addMethod("ChatActivityEnterView", "hideTopView", hideTopViewM);
    }

    static void resolveChatPullUpTargets(
            MappingContext ctx, DexScanner scanner, String chatActDesc, String baseFragmentDesc) {
        if (chatActDesc == null) return;

        // 1. Resolve ChatPullingDownDrawable via its unique 7-param constructor:
        //    (int account, View fragmentView, long dialogId, int folderId, int filterId, long topicId, ResourcesProvider)
        String pullDrawDesc = "Lorg/telegram/ui/ChatPullingDownDrawable;";
        if (!MappingContext.hasClass(scanner, pullDrawDesc)) {
            pullDrawDesc = scanner.findClassByPredicate(null, (desc, fs, ms) -> {
                for (DexScanner.MethodInfo m : ms) {
                    if ("<init>".equals(m.name) && m.paramDescs.length == 7
                            && "I".equals(m.paramDescs[0])
                            && "Landroid/view/View;".equals(m.paramDescs[1])
                            && "J".equals(m.paramDescs[2])
                            && "I".equals(m.paramDescs[3])
                            && "I".equals(m.paramDescs[4])
                            && "J".equals(m.paramDescs[5])
                            && m.paramDescs[6].startsWith("L")) {
                        return true;
                    }
                }
                return false;
            });
        }
        String pullDrawFld = null;
        if (pullDrawDesc != null) {
            ctx.addClass(ClassNames.CHAT_PULLING_DOWN_DRAWABLE, pullDrawDesc);
            pullDrawFld = MappingContext.hasFieldNamed(scanner, chatActDesc, "pullingDownDrawable")
                    ? "pullingDownDrawable"
                    : scanner.findSingleField(chatActDesc, false, pullDrawDesc);
            if (pullDrawFld != null) {
                ctx.addField("ChatActivity", "pullingDownDrawable", pullDrawFld);
            }
        }

        // 2. Resolve ChatActivity's GridLayoutManagerFixed inner class and scrollVerticallyBy(int, Recycler, State) -> int
        final String resolvedPullDrawDesc = pullDrawDesc;
        final String[] lmCls = new String[1];
        final String[] scrollMth = new String[1];
        final String[] thisFld = new String[1];
        final String[] offsetFld = new String[1];
        final String[] listViewFld = new String[1];
        final String[] isTopicFld = new String[1];
        final String[] visAnimFld = new String[1];
        final String[] visAnimSetM = new String[1];

        scanner.findClassByPredicate(null, (desc, fs, ms) -> {
            String outerFld = null;
            for (DexScanner.FieldInfo f : fs) {
                if (!f.isStatic && chatActDesc.equals(f.typeDesc)) {
                    outerFld = f.name;
                    break;
                }
            }
            if (outerFld == null) return false;
            for (DexScanner.MethodInfo m : ms) {
                if (m.isStatic || !"I".equals(m.returnDesc) || m.paramDescs.length != 3) continue;
                if (!"I".equals(m.paramDescs[0])
                        || !m.paramDescs[1].startsWith("L")
                        || !m.paramDescs[2].startsWith("L")) {
                    continue;
                }
                if (m.getInsnsSize() < 120) continue;
                boolean callsOverScroll = false;
                for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(
                        desc, m.name, m.paramDescs, "Landroid/view/View;")) {
                    if ("setOverScrollMode".equals(mr.name)) {
                        callsOverScroll = true;
                        break;
                    }
                }
                if (!callsOverScroll) continue;

                lmCls[0] = desc;
                scrollMth[0] = m.name;
                thisFld[0] = outerFld;

                // ChatActivity#pullingDownOffset (float field written directly or via synthetic accessor)
                if (MappingContext.hasFieldNamed(scanner, chatActDesc, "pullingDownOffset")) {
                    offsetFld[0] = "pullingDownOffset";
                } else {
                    for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                            desc, m.name, m.paramDescs, chatActDesc)) {
                        if ("F".equals(wf.typeDesc)) {
                            offsetFld[0] = wf.name;
                            break;
                        }
                    }
                    if (offsetFld[0] == null) {
                        for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(
                                desc, m.name, m.paramDescs, chatActDesc)) {
                            if (("V".equals(mr.returnDesc) || "F".equals(mr.returnDesc))
                                    && mr.paramDescs.length == 2
                                    && chatActDesc.equals(mr.paramDescs[0])
                                    && "F".equals(mr.paramDescs[1])) {
                                for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                                        chatActDesc, mr.name, mr.paramDescs, chatActDesc)) {
                                    if ("F".equals(wf.typeDesc)) {
                                        offsetFld[0] = wf.name;
                                        break;
                                    }
                                }
                                if (offsetFld[0] != null) break;
                            }
                        }
                    }
                }

                // ChatActivity#chatListView (ViewGroup subclass read directly or via synthetic accessor)
                if (MappingContext.hasFieldNamed(scanner, chatActDesc, "chatListView")) {
                    listViewFld[0] = "chatListView";
                } else {
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                            desc, m.name, m.paramDescs, chatActDesc)) {
                        if (rf.typeDesc.startsWith("L")
                                && scanner.isSubclassOf(rf.typeDesc, "Landroid/view/ViewGroup;")) {
                            listViewFld[0] = rf.name;
                            break;
                        }
                    }
                    if (listViewFld[0] == null) {
                        for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(
                                desc, m.name, m.paramDescs, chatActDesc)) {
                            if (mr.paramDescs.length == 1
                                    && chatActDesc.equals(mr.paramDescs[0])
                                    && mr.returnDesc.startsWith("L")
                                    && scanner.isSubclassOf(mr.returnDesc, "Landroid/view/ViewGroup;")) {
                                List<DexScanner.FieldInfo> sr = scanner.getReadInstanceFieldsInMethod(
                                        chatActDesc, mr.name, mr.paramDescs, chatActDesc);
                                if (!sr.isEmpty()) {
                                    listViewFld[0] = sr.get(0).name;
                                    break;
                                }
                            }
                        }
                    }
                }

                // Ordered bytecode scan for ChatActivity#isTopic and optional BoolAnimator visibility field
                if (MappingContext.hasFieldNamed(scanner, chatActDesc, "isTopic")) {
                    isTopicFld[0] = "isTopic";
                }
                if (m.dex != null && m.codeOff != 0) {
                    DexScanner.DexPart dex = m.dex;
                    ByteBuffer buf = dex.buf;
                    int insnsSize = m.getInsnsSize();
                    int insnsOff = m.codeOff + 16;
                    boolean sawSuper = false;
                    boolean sawOverScroll = false;
                    String lastZAfterSuper = null;
                    String visCandidateFld = null;
                    String visCandidateType = null;
                    int k = 0;
                    while (k < insnsSize) {
                        int op = buf.getShort(insnsOff + k * 2) & 0xFF;
                        int w = DexScanner.insnWidth(buf, insnsOff, k, insnsSize);
                        if (op == 0x6f || op == 0x75) {
                            sawSuper = true;
                        } else if (op == 0x55 && k + 1 < insnsSize && sawSuper && !sawOverScroll) {
                            String[] f = readDexField(dex, buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF);
                            if (f != null && chatActDesc.equals(f[0]) && "Z".equals(f[1])) {
                                lastZAfterSuper = f[2];
                            }
                        } else if (op == 0x54 && k + 1 < insnsSize && sawOverScroll) {
                            String[] f = readDexField(dex, buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF);
                            if (f != null && chatActDesc.equals(f[0])
                                    && f[1].startsWith("L")
                                    && !f[1].equals(resolvedPullDrawDesc)
                                    && !f[2].equals(listViewFld[0])
                                    && !scanner.isSubclassOf(f[1], "Landroid/view/ViewGroup;")
                                    && !scanner.isSubclassOf(f[1], "Landroid/view/View;")) {
                                visCandidateFld = f[2];
                                visCandidateType = f[1];
                            }
                        } else if ((op == 0x6e || op == 0x70 || op == 0x71 || op == 0x74 || op == 0x76 || op == 0x77)
                                && k + 1 < insnsSize) {
                            DexScanner.MethodRef ref = readDexMethod(dex, buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF);
                            if (ref != null) {
                                if ("Landroid/view/View;".equals(ref.ownerDesc)
                                        && "setOverScrollMode".equals(ref.name)) {
                                    sawOverScroll = true;
                                } else if (sawSuper && !sawOverScroll && isTopicFld[0] == null
                                        && resolvedPullDrawDesc != null
                                        && resolvedPullDrawDesc.equals(ref.ownerDesc)
                                        && "V".equals(ref.returnDesc) && ref.paramDescs.length == 0
                                        && lastZAfterSuper != null) {
                                    isTopicFld[0] = lastZAfterSuper;
                                } else if (sawOverScroll && chatActDesc.equals(ref.ownerDesc)
                                        && ref.paramDescs.length == 1
                                        && chatActDesc.equals(ref.paramDescs[0])
                                        && ref.returnDesc.startsWith("L")
                                        && !ref.returnDesc.equals(resolvedPullDrawDesc)
                                        && !scanner.isSubclassOf(ref.returnDesc, "Landroid/view/ViewGroup;")
                                        && !scanner.isSubclassOf(ref.returnDesc, "Landroid/view/View;")) {
                                    List<DexScanner.FieldInfo> sr = scanner.getReadInstanceFieldsInMethod(
                                            chatActDesc, ref.name, ref.paramDescs, chatActDesc);
                                    if (!sr.isEmpty()) {
                                        visCandidateFld = sr.get(0).name;
                                        visCandidateType = sr.get(0).typeDesc;
                                    }
                                } else if (sawOverScroll && "V".equals(ref.returnDesc)
                                        && ref.paramDescs.length == 2
                                        && "Z".equals(ref.paramDescs[0])
                                        && "Z".equals(ref.paramDescs[1])
                                        && visCandidateFld != null
                                        && ref.ownerDesc.equals(visCandidateType)) {
                                    visAnimFld[0] = visCandidateFld;
                                    visAnimSetM[0] = ref.name;
                                }
                            }
                        }
                        k += w;
                    }
                    if (isTopicFld[0] == null && lastZAfterSuper != null) {
                        isTopicFld[0] = lastZAfterSuper;
                    }
                }
                return true;
            }
            return false;
        });

        if (lmCls[0] != null) {
            ctx.addClass(ClassNames.CHAT_LAYOUT_MANAGER, lmCls[0]);
            if (scrollMth[0] != null) {
                ctx.addMethod("ChatActivity$ChatLayoutManager", "scrollVerticallyBy", scrollMth[0]);
            }
            if (thisFld[0] != null) {
                ctx.addField("ChatActivity$ChatLayoutManager", "this$0", thisFld[0]);
            }
        }
        if (offsetFld[0] != null) {
            ctx.addField("ChatActivity", "pullingDownOffset", offsetFld[0]);
        }
        if (listViewFld[0] != null) {
            ctx.addField("ChatActivity", "chatListView", listViewFld[0]);
        }
        if (isTopicFld[0] != null) {
            ctx.addField("ChatActivity", "isTopic", isTopicFld[0]);
        }
        if (visAnimFld[0] != null && visAnimSetM[0] != null) {
            ctx.addField("ChatActivity", "animatorPullingDownContainerVisibility", visAnimFld[0]);
            ctx.addMethod("ChatPullingDownVisAnimator", "setValue", visAnimSetM[0]);
        }

        // 3. Optional secondary guard: ChatActivity#animateToNextChat()V
        if (pullDrawFld != null && baseFragmentDesc != null) {
            String animMth = null;
            if (MappingContext.hasZeroArgMethodNamed(scanner, chatActDesc, "animateToNextChat")) {
                animMth = "animateToNextChat";
            } else {
                for (DexScanner.MethodInfo m : scanner.getMethods(chatActDesc)) {
                    if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
                    boolean readsPull = false;
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                            chatActDesc, m.name, m.paramDescs, chatActDesc)) {
                        if (pullDrawFld.equals(rf.name)) {
                            readsPull = true;
                            break;
                        }
                    }
                    if (!readsPull) continue;
                    boolean callsPresent = false;
                    for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(
                            chatActDesc, m.name, m.paramDescs, null)) {
                        if ("Z".equals(mr.returnDesc) && mr.paramDescs.length == 2
                                && baseFragmentDesc.equals(mr.paramDescs[0])
                                && "Z".equals(mr.paramDescs[1])) {
                            callsPresent = true;
                            break;
                        }
                    }
                    if (callsPresent) {
                        animMth = m.name;
                        break;
                    }
                }
            }
            if (animMth != null) {
                ctx.addMethod("ChatActivity", "animateToNextChat", animMth);
            }
        }
    }

    private static DexScanner.MethodInfo findChatShowFieldPanelMethod(DexScanner scanner, String chatActDesc) {
        DexScanner.MethodInfo best = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(chatActDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length < 8) continue;
            if (!"Z".equals(m.paramDescs[0])) continue;
            boolean hasList = false;
            for (String p : m.paramDescs) {
                if ("Ljava/util/ArrayList;".equals(p)) {
                    hasList = true;
                    break;
                }
            }
            if (!hasList || !m.usesString("answered_")) continue;
            if (best == null || m.getInsnsSize() > best.getInsnsSize()) {
                best = m;
            }
        }
        return best;
    }

    private static String findPreviewParamsInForwardHelper(
            DexScanner scanner, String chatActDesc, DexScanner.MethodRef helperRef) {
        for (DexScanner.MethodInfo m : scanner.getMethods(chatActDesc)) {
            if (!m.name.equals(helperRef.name) || !Arrays.equals(m.paramDescs, helperRef.paramDescs)) continue;
            DexScanner.DexPart dex = m.dex;
            ByteBuffer buf = dex.buf;
            int insnsSize = m.getInsnsSize();
            int insnsOff = m.codeOff + 16;
            int k = 0;
            boolean sawFwd = false;
            while (k < insnsSize) {
                int op = buf.getShort(insnsOff + k * 2) & 0xFF;
                int w = DexScanner.insnWidth(buf, insnsOff, k, insnsSize);
                if (!sawFwd && (op == 0x6e || op == 0x70 || op == 0x74 || op == 0x76) && k + 1 < insnsSize) {
                    DexScanner.MethodRef ref = readDexMethod(dex, buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF);
                    if (ref != null && chatActDesc.equals(ref.ownerDesc) && ref.paramDescs.length >= 4
                            && "Ljava/util/ArrayList;".equals(ref.paramDescs[0])) {
                        sawFwd = true;
                    }
                } else if (sawFwd && op == 0x5b && k + 1 < insnsSize) {
                    String[] f = readDexField(dex, buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF);
                    if (f != null && chatActDesc.equals(f[0])) {
                        return f[2];
                    }
                }
                k += w;
            }
        }
        return null;
    }

    private static DexScanner.MethodRef readDexMethod(DexScanner.DexPart part, int mIdx) {
        if (mIdx < 0 || mIdx >= part.methSz) return null;
        int cIdx = part.buf.getShort(part.methOff + mIdx * 8) & 0xFFFF;
        int pIdx = part.buf.getShort(part.methOff + mIdx * 8 + 2) & 0xFFFF;
        int nIdx = part.buf.getInt(part.methOff + mIdx * 8 + 4);
        return new DexScanner.MethodRef(part.getType(cIdx), part.getString(nIdx),
                part.getProtoParams(pIdx), part.getProtoReturn(pIdx));
    }

    private static String[] readDexField(DexScanner.DexPart part, int fIdx) {
        if (fIdx < 0 || fIdx >= part.fieldSz) return null;
        int cIdx = part.buf.getShort(part.fieldOff + fIdx * 8) & 0xFFFF;
        int tIdx = part.buf.getShort(part.fieldOff + fIdx * 8 + 2) & 0xFFFF;
        int nIdx = part.buf.getInt(part.fieldOff + fIdx * 8 + 4);
        return new String[]{part.getType(cIdx), part.getType(tIdx), part.getString(nIdx)};
    }


    static String findActionBarMenuOnItemClick(DexScanner scanner, String actionBarDesc) {
        String found = scanner.findClassByPredicate("Lorg/telegram/ui/ActionBar/", (desc, fields, methods) -> {
            if (methods.size() > 3 || fields.size() > 3) return false;
            boolean hasBoolNoArgs = false;
            boolean hasVoidInt = false;
            for (DexScanner.MethodInfo m : methods) {
                if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 0) {
                    hasBoolNoArgs = true;
                }
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1 && "I".equals(m.paramDescs[0])) {
                    hasVoidInt = true;
                }
            }
            return hasBoolNoArgs && hasVoidInt;
        });
        if (found == null && actionBarDesc != null) {
            for (DexScanner.MethodInfo am : scanner.getMethods(actionBarDesc)) {
                if (!am.isStatic && "V".equals(am.returnDesc) && am.paramDescs.length == 1) {
                    String cand = am.paramDescs[0];
                    if (!cand.startsWith("L") || cand.startsWith("Ljava/") || cand.startsWith("Landroid/")) continue;
                    List<DexScanner.MethodInfo> cm = scanner.getMethods(cand);
                    List<DexScanner.FieldInfo> cf = scanner.getFields(cand);
                    if (cm.size() <= 4 && cf.size() <= 3) {
                        boolean hasBoolNoArgs = false;
                        boolean hasVoidInt = false;
                        for (DexScanner.MethodInfo m : cm) {
                            if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 0) hasBoolNoArgs = true;
                            if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1 && "I".equals(m.paramDescs[0])) hasVoidInt = true;
                        }
                        if (hasBoolNoArgs && hasVoidInt) {
                            return cand;
                        }
                    }
                }
            }
        }
        return found;
    }

    /**
     * Full-R8 fallback (e.g. Nekogram where R8 horizontally merges {@code ActionBarMenuOnItemClick}
     * into a shared base class and inlines {@code setActionBarMenuOnItemClick}):
     * traces {@code ActionBar -> ActionBarMenu (LinearLayout) -> onItemClick(int) -> actionBar.cbField.onItemClick(int)}.
     * Returns {@code {abMenuClickDesc, cbFieldName, onItemClickMethodName}} or {@code null}.
     */
    static String[] findActionBarMenuOnItemClickViaMenu(DexScanner scanner, String actionBarDesc) {
        if (scanner == null || actionBarDesc == null) return null;
        Set<String> seenMenus = new HashSet<>();
        for (DexScanner.FieldInfo abField : scanner.getFields(actionBarDesc)) {
            if (abField.isStatic) continue;
            String menuDesc = abField.typeDesc;
            if (!menuDesc.startsWith("L") || menuDesc.startsWith("Ljava/")
                    || menuDesc.startsWith("Landroid/") || menuDesc.startsWith("Landroidx/")) {
                continue;
            }
            if (!seenMenus.add(menuDesc)) continue;
            if (!scanner.isSubclassOf(menuDesc, "Landroid/widget/LinearLayout;")) continue;
            for (DexScanner.MethodInfo m : scanner.getMethods(menuDesc)) {
                if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 1
                        || !"I".equals(m.paramDescs[0]) || m.getInsnsSize() > 25) {
                    continue;
                }
                List<DexScanner.FieldInfo> reads = scanner.getReadInstanceFieldsInMethod(
                        menuDesc, m.name, m.paramDescs, actionBarDesc);
                List<DexScanner.MethodRef> calls = scanner.getCalledMethodsInMethod(
                        menuDesc, m.name, m.paramDescs, null);
                for (DexScanner.FieldInfo r : reads) {
                    if (r.isStatic || !r.typeDesc.startsWith("L")) continue;
                    for (DexScanner.MethodRef c : calls) {
                        if (r.typeDesc.equals(c.ownerDesc)
                                && "V".equals(c.returnDesc)
                                && c.paramDescs.length == 1
                                && "I".equals(c.paramDescs[0])) {
                            return new String[]{r.typeDesc, r.name, c.name};
                        }
                    }
                }
            }
        }
        return null;
    }


    static String findChatMessageCell(DexScanner scanner, String msgObjDesc) {
        String found = scanner.findClassByPredicate("Lorg/telegram/ui/Cells/", (desc, fields, methods) ->
                fields.size() > 300 && methods.size() > 200);
        if (found != null) return found;
        found = scanner.findClassByPredicate(null, (desc, fields, methods) -> {
            if (fields.size() <= 250 || methods.size() <= 150) return false;
            if (desc.contains("$") || desc.startsWith("Landroidx/") || desc.startsWith("Landroid/")) return false;
            if (msgObjDesc == null) return scanner.isSubclassOf(desc, "Landroid/view/ViewGroup;")
                    || scanner.isSubclassOf(desc, "Landroid/view/View;");
            for (DexScanner.MethodInfo m : methods) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1
                        && msgObjDesc.equals(m.paramDescs[0]) && m.readsFieldNamed("date")) {
                    return true;
                }
            }
            return false;
        });
        if (found != null) return found;
        return scanner.findClassByPredicate(null, (desc, fields, methods) -> {
            if (fields.size() <= 250 || methods.size() <= 150) return false;
            if (desc.contains("$") || desc.startsWith("Landroidx/") || desc.startsWith("Landroid/")) return false;
            if (msgObjDesc == null) return false;
            for (DexScanner.MethodInfo m : methods) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1
                        && msgObjDesc.equals(m.paramDescs[0]) && m.getInsnsSize() > 1000) {
                    return true;
                }
            }
            return false;
        });
    }

    static void resolveSettingsClasses(MappingContext ctx, DexScanner scanner) {
        final String[] uItemDescHolder = new String[1];
        final String[] factoryOfName = new String[1];
        final String[][] factoryOfParams = new String[1][];
        final String[] factoryBindName = new String[1];

        String factoryDesc = scanner.findClassByPredicate("Lorg/telegram/ui/", (desc, fields, methods) -> {
            if (desc.contains("/Components/")) return false;
            for (DexScanner.MethodInfo m : methods) {
                if (m.isStatic && !desc.equals(m.returnDesc)
                        && m.returnDesc.startsWith("Lorg/telegram/ui/Components/")
                        && (m.paramDescs.length == 7 || m.paramDescs.length == 6)
                        && "I".equals(m.paramDescs[0]) && "I".equals(m.paramDescs[1])
                        && "I".equals(m.paramDescs[2]) && "I".equals(m.paramDescs[3])
                        && "Ljava/lang/CharSequence;".equals(m.paramDescs[4])
                        && "Ljava/lang/CharSequence;".equals(m.paramDescs[5])) {
                    uItemDescHolder[0] = m.returnDesc;
                    factoryOfName[0] = m.name;
                    factoryOfParams[0] = m.paramDescs;
                    return true;
                }
            }
            return false;
        });
        if (factoryDesc == null) {
            factoryDesc = scanner.findClassByPredicate(null, (desc, fields, methods) -> {
                if (desc.contains("/Components/") || desc.startsWith("Ljava/") || desc.startsWith("Landroid/")) return false;
                for (DexScanner.MethodInfo m : methods) {
                    if (m.isStatic && !desc.equals(m.returnDesc)
                            && m.returnDesc.startsWith("L")
                            && !m.returnDesc.startsWith("Ljava/") && !m.returnDesc.startsWith("Landroid/")
                            && (m.paramDescs.length == 7 || m.paramDescs.length == 6)
                            && "I".equals(m.paramDescs[0]) && "I".equals(m.paramDescs[1])
                            && "I".equals(m.paramDescs[2]) && "I".equals(m.paramDescs[3])
                            && "Ljava/lang/CharSequence;".equals(m.paramDescs[4])
                            && "Ljava/lang/CharSequence;".equals(m.paramDescs[5])) {
                        uItemDescHolder[0] = m.returnDesc;
                        factoryOfName[0] = m.name;
                        factoryOfParams[0] = m.paramDescs;
                        return true;
                    }
                }
                return false;
            });
        }

        if (factoryDesc == null || uItemDescHolder[0] == null) return;
        final String resolvedFactoryDesc = factoryDesc;
        String uItemDesc = uItemDescHolder[0];

        ctx.addClass("org.telegram.ui.SettingsActivity$SettingCell$Factory", factoryDesc);
        ctx.addMethod("SettingsActivity$SettingCell$Factory", "of", factoryOfName[0]);
        ctx.addClass(ClassNames.UITEM, uItemDesc);

        // Find bindView on Factory: (View, UItem, Z, ...) -> V
        for (DexScanner.MethodInfo m : scanner.getMethods(factoryDesc)) {
            if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length >= 3
                    && "Landroid/view/View;".equals(m.paramDescs[0])
                    && uItemDesc.equals(m.paramDescs[1])
                    && "Z".equals(m.paramDescs[2])) {
                factoryBindName[0] = m.name;
                break;
            }
        }
        if (factoryBindName[0] != null) {
            ctx.addMethod("SettingsActivity$SettingCell$Factory", "bindView", factoryBindName[0]);
        }

        // Primary (Telegram 13.4+ R8-repackaged & standard): resolve SettingCell from Factory#createView constructor call
        String settingCellDesc = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(factoryDesc)) {
            if (m.isStatic
                    || (!"Landroid/view/View;".equals(m.returnDesc) && !isViewSubclass(scanner, m.returnDesc))
                    || m.paramDescs.length < 1 || !"Landroid/content/Context;".equals(m.paramDescs[0])) {
                continue;
            }
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    factoryDesc, m.name, m.paramDescs, null)) {
                if ("<init>".equals(ref.name)
                        && isViewSubclass(scanner, ref.ownerDesc)
                        && !scanner.getFields(ref.ownerDesc).isEmpty()) {
                    settingCellDesc = ref.ownerDesc;
                    break;
                }
            }
            if (settingCellDesc != null) break;
        }
        // Fallback for nested Factory subclasses when createView delegates indirectly
        if (settingCellDesc == null) {
            int dollarIdx = factoryDesc.lastIndexOf('$');
            if (dollarIdx > 0) {
                String outerCand = factoryDesc.substring(0, dollarIdx) + ";";
                if (isViewSubclass(scanner, outerCand) && !scanner.getFields(outerCand).isEmpty()) {
                    settingCellDesc = outerCand;
                }
            }
        }
        if (settingCellDesc != null) {
            List<DexScanner.FieldInfo> cellFields = scanner.getFields(settingCellDesc);
            if (!cellFields.isEmpty()) {
                ctx.addClass(ClassNames.SETTINGS_ACTIVITY_SETTING_CELL, settingCellDesc);

                DexScanner.MethodInfo bestSet = null;
                int bestSetSize = -1;
                for (DexScanner.MethodInfo m : scanner.getMethods(settingCellDesc)) {
                    if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length >= 6
                            && "I".equals(m.paramDescs[0]) && "I".equals(m.paramDescs[1]) && "I".equals(m.paramDescs[2])
                            && "Ljava/lang/CharSequence;".equals(m.paramDescs[3])
                            && "Ljava/lang/CharSequence;".equals(m.paramDescs[4])) {
                        int sz = m.getInsnsSize();
                        if (sz > bestSetSize) {
                            bestSetSize = sz;
                            bestSet = m;
                        }
                    }
                }

                String iconField = null;
                if (bestSet != null) {
                    ctx.addMethod("SettingsActivity$SettingCell", "set", bestSet.name);
                    for (DexScanner.FieldInfo f : scanner.getReadInstanceFieldsInMethod(
                            settingCellDesc, bestSet.name, bestSet.paramDescs, settingCellDesc)) {
                        if (!f.isStatic && ("Landroid/widget/ImageView;".equals(f.typeDesc)
                                || scanner.isSubclassOf(f.typeDesc, "Landroid/widget/ImageView;"))) {
                            iconField = f.name;
                            break;
                        }
                    }
                }

                if (iconField == null) {
                    String uniqueImgField = null;
                    int imgCount = 0;
                    for (DexScanner.FieldInfo f : cellFields) {
                        if (!f.isStatic && "Landroid/widget/ImageView;".equals(f.typeDesc)) {
                            if ("iconView".equals(f.name)) {
                                iconField = f.name;
                            }
                            uniqueImgField = f.name;
                            imgCount++;
                        }
                    }
                    if (iconField == null && imgCount == 1) {
                        iconField = uniqueImgField;
                    }
                }
                if (iconField != null) {
                    ctx.addField("SettingsActivity$SettingCell", "iconView", iconField);
                }
            }
        }

        // Resolve UItem fields from Factory static->UItem overloads (largest overload first)
        List<DexScanner.MethodInfo> ofOverloads = new ArrayList<>();
        for (DexScanner.MethodInfo m : scanner.getMethods(factoryDesc)) {
            if (m.isStatic && uItemDesc.equals(m.returnDesc)) {
                ofOverloads.add(m);
            }
        }
        ofOverloads.sort((a, b) -> Integer.compare(b.paramDescs.length, a.paramDescs.length));
        String firstInt = null;
        String cs1 = null, cs2 = null;
        for (DexScanner.MethodInfo m : ofOverloads) {
            for (DexScanner.FieldInfo f : scanner.getWrittenFieldsInMethod(factoryDesc, m.name, m.paramDescs, uItemDesc)) {
                if ("I".equals(f.typeDesc) && firstInt == null) {
                    firstInt = f.name;
                } else if ("Ljava/lang/CharSequence;".equals(f.typeDesc)) {
                    if (cs1 == null) cs1 = f.name;
                    else if (cs2 == null && !f.name.equals(cs1)) cs2 = f.name;
                }
            }
            if (firstInt != null && cs1 != null && cs2 != null) break;
        }
        if (firstInt != null) ctx.addField("UItem", "id", firstInt);
        if (cs1 != null) ctx.addField("UItem", "text", cs1);
        if (cs2 != null) ctx.addField("UItem", "subtext", cs2);

        // Find SettingsActivity by ranking top-level classes by total calls to Factory returning UItem in ArrayList methods
        final String[] bestSettingsDesc = new String[1];
        final String[] bestFillName = new String[1];
        final String[] bestUniversalAdapter = new String[1];
        final int[] bestCallScore = new int[]{0};

        scanSettingsActivityCandidates(
                scanner, "Lorg/telegram/ui/", resolvedFactoryDesc, uItemDesc, false,
                bestSettingsDesc, bestFillName, bestUniversalAdapter, bestCallScore);

        if ((bestSettingsDesc[0] == null || bestCallScore[0] < 15)
                && !MappingContext.hasClass(scanner, "Lorg/telegram/ui/SettingsActivity;")) {
            scanSettingsActivityCandidates(
                    scanner, null, resolvedFactoryDesc, uItemDesc, true,
                    bestSettingsDesc, bestFillName, bestUniversalAdapter, bestCallScore);
        }

        if (bestSettingsDesc[0] != null && bestCallScore[0] >= 15) {
            String settingsDesc = bestSettingsDesc[0];
            ctx.addClass("org.telegram.ui.SettingsActivity", settingsDesc);
            if (bestUniversalAdapter[0] != null) {
                ctx.addClass(ClassNames.UNIVERSAL_ADAPTER, bestUniversalAdapter[0]);
            }
            if (bestFillName[0] != null) {
                ctx.addMethod("SettingsActivity", "fillItems", bestFillName[0]);
            }

            DexScanner.MethodInfo bestClick = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(settingsDesc)) {
                if (!"V".equals(m.returnDesc) || m.codeOff == 0) continue;
                if (m.paramDescs.length < 1 || m.paramDescs.length > 5) continue;
                boolean takesUItem = false;
                for (String p : m.paramDescs) {
                    if (uItemDesc.equals(p)) {
                        takesUItem = true;
                        break;
                    }
                }
                if (!takesUItem) continue;
                if ("onClick".equals(m.name)) {
                    bestClick = m;
                    break;
                }
                if (bestClick == null || m.getInsnsSize() > bestClick.getInsnsSize()) {
                    bestClick = m;
                }
            }
            if (bestClick != null) {
                ctx.addMethod("SettingsActivity", "onClick", bestClick.name);
            }
        } else {
            // Fallback for R8-inlined SettingsActivity lambdas (e.g. Nekogram root-repackaged lambdas)
            final String[] lambdaClass = new String[1];
            final String[] lambdaMethod = new String[1];
            final int[] lambdaScore = new int[]{0};
            final String finalFactoryDesc = factoryDesc;
            scanner.findClassByPredicate(null, (desc, fields, methods) -> {
                if (desc.equals(finalFactoryDesc) || desc.startsWith("Ljava/") || desc.startsWith("Landroid/")) {
                    return false;
                }
                for (DexScanner.MethodInfo m : methods) {
                    if (m.codeOff == 0) continue;
                    int callCount = 0;
                    for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(desc, m.name, m.paramDescs, finalFactoryDesc)) {
                        if (uItemDesc.equals(mr.returnDesc)) {
                            callCount++;
                        }
                    }
                    if (callCount > lambdaScore[0]) {
                        lambdaScore[0] = callCount;
                        lambdaClass[0] = desc;
                        lambdaMethod[0] = m.name;
                    }
                }
                return false;
            });

            if (lambdaClass[0] != null && lambdaScore[0] >= 15) {
                String directSettingsDesc = "Lorg/telegram/ui/SettingsActivity;";
                ctx.addClass("org.telegram.ui.SettingsActivity",
                        MappingContext.hasClass(scanner, directSettingsDesc) ? directSettingsDesc : lambdaClass[0]);
                ctx.addClass("org.telegram.ui.SettingsActivity$FillItemsLambda", lambdaClass[0]);
                ctx.addMethod("SettingsActivity", "fillItems", lambdaMethod[0]);

                if (MappingContext.hasClass(scanner, directSettingsDesc)) {
                    Set<String> clickCandidates = new HashSet<>();
                    for (DexScanner.MethodInfo m : scanner.getMethods(directSettingsDesc)) {
                        if (m.codeOff == 0) continue;
                        for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(directSettingsDesc, m.name, m.paramDescs, null)) {
                            if ("<init>".equals(mr.name) && mr.paramDescs.length == 1
                                    && directSettingsDesc.equals(mr.paramDescs[0])
                                    && !mr.ownerDesc.equals(directSettingsDesc)) {
                                clickCandidates.add(mr.ownerDesc);
                            }
                        }
                    }
                    String bestClickCls = null;
                    DexScanner.MethodInfo bestClickMeth = null;
                    for (String cand : clickCandidates) {
                        for (DexScanner.MethodInfo cm : scanner.getMethods(cand)) {
                            if (!cm.isStatic && "V".equals(cm.returnDesc) && cm.paramDescs.length == 5
                                    && cm.getInsnsSize() > 100) {
                                if (bestClickMeth == null || cm.getInsnsSize() > bestClickMeth.getInsnsSize()) {
                                    bestClickMeth = cm;
                                    bestClickCls = cand;
                                }
                            }
                        }
                    }
                    if (bestClickCls != null && bestClickMeth != null) {
                        ctx.addClass("org.telegram.ui.SettingsActivity$OnClickLambda", bestClickCls);
                        ctx.addMethod("SettingsActivity", "onClick", bestClickMeth.name);
                    }
                }
                return;
            }

            String directSettingsDesc = "Lorg/telegram/ui/SettingsActivity;";
            String fill = null, click = null, universalAdapterDesc = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(directSettingsDesc)) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 2
                        && "Ljava/util/ArrayList;".equals(m.paramDescs[0])
                        && m.paramDescs[1].startsWith("Lorg/telegram/ui/Components/")) {
                    fill = m.name;
                    universalAdapterDesc = m.paramDescs[1];
                } else if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 5
                        && uItemDesc.equals(m.paramDescs[0])
                        && "Landroid/view/View;".equals(m.paramDescs[1])
                        && "I".equals(m.paramDescs[2])
                        && "F".equals(m.paramDescs[3])
                        && "F".equals(m.paramDescs[4])) {
                    if (click == null || "onClick".equals(m.name)) {
                        click = m.name;
                    }
                }
            }
            if (fill != null || click != null) {
                ctx.addClass("org.telegram.ui.SettingsActivity", directSettingsDesc);
                if (universalAdapterDesc != null) {
                    ctx.addClass(ClassNames.UNIVERSAL_ADAPTER, universalAdapterDesc);
                }
                if (fill != null) ctx.addMethod("SettingsActivity", "fillItems", fill);
                if (click != null) ctx.addMethod("SettingsActivity", "onClick", click);
            }
        }
    }

    private static void scanSettingsActivityCandidates(
            DexScanner scanner, String pkgPrefix, String resolvedFactoryDesc, String uItemDesc,
            boolean requireSuperNotObject, String[] bestSettingsDesc, String[] bestFillName,
            String[] bestUniversalAdapter, int[] bestCallScore) {
        scanner.findClassByPredicate(pkgPrefix, (desc, fields, methods) -> {
            if (desc.equals(resolvedFactoryDesc) || desc.contains("$")
                    || desc.contains("/Components/") || desc.contains("/Cells/")
                    || desc.startsWith("Ljava/") || desc.startsWith("Landroid/") || desc.startsWith("Landroidx/")) {
                return false;
            }
            if (requireSuperNotObject && "Ljava/lang/Object;".equals(scanner.getSuperClass(desc))) {
                return false;
            }
            int totalCalls = 0;
            String localBestFill = null;
            int localBestFillCalls = 0;
            String localAdapter = null;
            for (DexScanner.MethodInfo m : methods) {
                if (m.codeOff == 0) continue;
                boolean hasArrayList = false;
                for (String p : m.paramDescs) {
                    if ("Ljava/util/ArrayList;".equals(p)) {
                        hasArrayList = true;
                        break;
                    }
                }
                if (!hasArrayList) continue;
                int callCount = 0;
                for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(desc, m.name, m.paramDescs, resolvedFactoryDesc)) {
                    if (uItemDesc.equals(mr.returnDesc)) {
                        callCount++;
                    }
                }
                if (callCount > 0) {
                    totalCalls += callCount;
                    if (callCount > localBestFillCalls) {
                        localBestFillCalls = callCount;
                        localBestFill = m.name;
                        localAdapter = null;
                        for (String p : m.paramDescs) {
                            boolean adapterPkgOk = pkgPrefix != null
                                    ? p.startsWith("Lorg/telegram/ui/Components/")
                                    : (p.startsWith("L") && !p.startsWith("Ljava/") && !p.startsWith("Landroid/"));
                            if (adapterPkgOk && !uItemDesc.equals(p)) {
                                localAdapter = p;
                                break;
                            }
                        }
                    }
                }
            }
            if (totalCalls > bestCallScore[0]) {
                bestCallScore[0] = totalCalls;
                bestSettingsDesc[0] = desc;
                bestFillName[0] = localBestFill;
                bestUniversalAdapter[0] = localAdapter;
            }
            return false;
        });
    }

    static void resolveDrawerClasses(MappingContext ctx, DexScanner scanner, String launchActDesc) {
        String dlaDesc = "Lorg/telegram/ui/Adapters/DrawerLayoutAdapter;";
        String dlcDesc = "Lorg/telegram/ui/ActionBar/DrawerLayoutContainer;";
        if (!MappingContext.hasClass(scanner, dlaDesc)) {
            return;
        }
        ctx.addClass(ClassNames.DRAWER_LAYOUT_ADAPTER, dlaDesc);

        String itemDesc = "Lorg/telegram/ui/Adapters/DrawerLayoutAdapter$Item;";
        if (MappingContext.hasClass(scanner, itemDesc)) {
            ctx.addClass("org.telegram.ui.Adapters.DrawerLayoutAdapter$Item", itemDesc);
        }

        // LaunchActivity fields: drawerLayoutAdapter and drawerLayoutContainer
        if (launchActDesc != null) {
            String dlaField = MappingContext.hasFieldNamed(scanner, launchActDesc, "drawerLayoutAdapter")
                    ? "drawerLayoutAdapter"
                    : scanner.findSingleField(launchActDesc, false, dlaDesc);
            if (dlaField != null) {
                ctx.addField("LaunchActivity", "drawerLayoutAdapter", dlaField);
            }
            String dlcField = MappingContext.hasFieldNamed(scanner, launchActDesc, "drawerLayoutContainer")
                    ? "drawerLayoutContainer"
                    : scanner.findSingleField(launchActDesc, false, dlcDesc);
            if (dlcField != null) {
                ctx.addField("LaunchActivity", "drawerLayoutContainer", dlcField);
            }
        }

        String resetItemsMethod = null;
        if (MappingContext.hasMethodNamed(scanner, dlaDesc, "resetItems")) {
            resetItemsMethod = "resetItems";
        } else if (MappingContext.hasClass(scanner, itemDesc)) {
            for (DexScanner.MethodInfo m : scanner.getMethods(dlaDesc)) {
                if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 0
                        || m.getInsnsSize() < 120) {
                    continue;
                }
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                        dlaDesc, m.name, m.paramDescs, itemDesc)) {
                    if ("<init>".equals(ref.name)) {
                        resetItemsMethod = m.name;
                        break;
                    }
                }
                if (resetItemsMethod != null) break;
            }
        }
        if (resetItemsMethod != null) {
            ctx.addMethod("DrawerLayoutAdapter", "resetItems", resetItemsMethod);
        }

        // LaunchActivity drawer item click handler (View, int, float, float)V — used to resolve obfuscated getId/closeDrawer.
        DexScanner.MethodInfo drawerClickHandler = null;
        if (launchActDesc != null) {
            for (DexScanner.MethodInfo m : scanner.getMethods(launchActDesc)) {
                if (!m.isStatic && m.paramDescs.length == 4
                        && "Landroid/view/View;".equals(m.paramDescs[0])
                        && "I".equals(m.paramDescs[1])
                        && "F".equals(m.paramDescs[2])
                        && "F".equals(m.paramDescs[3])) {
                    drawerClickHandler = m;
                    break;
                }
            }
        }

        String getIdMethod = null;
        if (MappingContext.hasMethodNamed(scanner, dlaDesc, "getId")) {
            getIdMethod = "getId";
        } else if (drawerClickHandler != null) {
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    launchActDesc, drawerClickHandler.name, drawerClickHandler.paramDescs, dlaDesc)) {
                if ("I".equals(ref.returnDesc) && ref.paramDescs.length == 1
                        && "I".equals(ref.paramDescs[0])) {
                    getIdMethod = ref.name;
                    break;
                }
            }
        }
        if (getIdMethod != null) {
            ctx.addMethod("DrawerLayoutAdapter", "getId", getIdMethod);
        }

        String closeDrawerMethod = null;
        if (MappingContext.hasMethodNamed(scanner, dlcDesc, "closeDrawer")) {
            closeDrawerMethod = "closeDrawer";
        } else if (drawerClickHandler != null) {
            Map<String, Integer> dlcCallCounts = new HashMap<>();
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    launchActDesc, drawerClickHandler.name, drawerClickHandler.paramDescs, dlcDesc)) {
                if ("V".equals(ref.returnDesc)
                        && (ref.paramDescs.length == 0
                        || (ref.paramDescs.length == 1 && "Z".equals(ref.paramDescs[0])))) {
                    dlcCallCounts.merge(ref.name, 1, Integer::sum);
                }
            }
            int bestCount = 0;
            for (Map.Entry<String, Integer> e : dlcCallCounts.entrySet()) {
                if (e.getValue() > bestCount) {
                    bestCount = e.getValue();
                    closeDrawerMethod = e.getKey();
                }
            }
        }
        if (closeDrawerMethod != null) {
            ctx.addMethod("DrawerLayoutContainer", "closeDrawer", closeDrawerMethod);
        }

        String itemsField = null;
        if (MappingContext.hasFieldNamed(scanner, dlaDesc, "items")) {
            itemsField = "items";
        } else if (getIdMethod != null) {
            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                    dlaDesc, getIdMethod, new String[]{"I"}, dlaDesc)) {
                if ("Ljava/util/ArrayList;".equals(rf.typeDesc)) {
                    itemsField = rf.name;
                    break;
                }
            }
        }
        if (itemsField != null) {
            ctx.addField("DrawerLayoutAdapter", "items", itemsField);
        }
    }

    static String findTheme(DexScanner scanner) {
        DexScanner.ClassPredicate pred = (desc, fields, methods) -> {
            int staticInts = 0;
            int staticTextPaints = 0;
            int staticPaints = 0;
            for (DexScanner.FieldInfo f : fields) {
                if (f.isStatic) {
                    if ("I".equals(f.typeDesc)) staticInts++;
                    else if ("Landroid/text/TextPaint;".equals(f.typeDesc)) staticTextPaints++;
                    else if ("Landroid/graphics/Paint;".equals(f.typeDesc)) staticPaints++;
                }
            }
            return staticInts > 200 && (staticTextPaints >= 5 || staticPaints >= 10);
        };
        String found = scanner.findClassByPredicate("Lorg/telegram/ui/ActionBar/", pred);
        return found != null ? found : scanner.findClassByPredicate(null, pred);
    }

    static String findIsCurrentThemeDark(
            DexScanner scanner, String themeDesc, String themeInfoDesc, String infoIsDark) {
        String bestPrimary = null;
        int bestPrimarySize = Integer.MAX_VALUE;
        String bestFieldMatch = null;
        int bestFieldSize = Integer.MAX_VALUE;
        String bestFallback = null;
        int bestFallbackSize = 0;

        String[] noArgs = new String[0];
        for (DexScanner.MethodInfo m : scanner.getMethods(themeDesc)) {
            if (!m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 0 || m.codeOff == 0) {
                continue;
            }
            int insns = m.getInsnsSize();
            boolean hasXor = scanner.methodHasOpcode(themeDesc, m.name, noArgs, 0x97, 0xb7, 0xd7, 0xdf);

            if (themeInfoDesc != null && infoIsDark != null && !hasXor) {
                boolean callsInfoIsDark = false;
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(themeDesc, m.name, noArgs, themeInfoDesc)) {
                    if (infoIsDark.equals(ref.name) && ref.paramDescs.length == 0 && "Z".equals(ref.returnDesc)) {
                        callsInfoIsDark = true;
                        break;
                    }
                }
                if (callsInfoIsDark && insns < bestPrimarySize) {
                    bestPrimarySize = insns;
                    bestPrimary = m.name;
                }
            }

            if (hasXor || !scanner.getCalledMethodsInMethod(themeDesc, m.name, noArgs, "Ljava/lang/System;").isEmpty()) {
                continue;
            }
            if (themeInfoDesc != null) {
                boolean readsThemeInfo = false;
                for (DexScanner.FieldInfo rf : scanner.getReadStaticFieldsInMethod(themeDesc, m.name, noArgs, themeDesc)) {
                    if (themeInfoDesc.equals(rf.typeDesc)) {
                        readsThemeInfo = true;
                        break;
                    }
                }
                if (readsThemeInfo && insns < bestFieldSize) {
                    bestFieldSize = insns;
                    bestFieldMatch = m.name;
                }
            }
            if (insns > bestFallbackSize) {
                bestFallbackSize = insns;
                bestFallback = m.name;
            }
        }
        if (bestPrimary != null) return bestPrimary;
        if (bestFieldMatch != null) return bestFieldMatch;
        return bestFallback;
    }

    static void resolveAlertDialog(MappingContext ctx, DexScanner scanner) {
        String builderDesc = DexScanner.javaToDesc(ClassNames.ALERT_DIALOG_BUILDER);
        List<DexScanner.MethodInfo> methods = scanner.getMethods(builderDesc);
        if (methods.isEmpty()) return;

        // Identify Dialog class from parameterless () -> ActionBar/ or Dialog subclass methods (create & show)
        Map<String, Integer> retCounts = new HashMap<>();
        for (DexScanner.MethodInfo m : methods) {
            if (!m.isStatic && m.paramDescs.length == 0 && m.returnDesc.startsWith("Lorg/telegram/ui/ActionBar/")) {
                retCounts.put(m.returnDesc, retCounts.getOrDefault(m.returnDesc, 0) + 1);
            }
        }
        if (retCounts.isEmpty()) {
            for (DexScanner.MethodInfo m : methods) {
                if (!m.isStatic && m.paramDescs.length == 0 && m.returnDesc.startsWith("L")
                        && !m.returnDesc.startsWith("Ljava/") && !m.returnDesc.startsWith("Landroid/")
                        && scanner.isSubclassOf(m.returnDesc, "Landroid/app/Dialog;")) {
                    retCounts.put(m.returnDesc, retCounts.getOrDefault(m.returnDesc, 0) + 1);
                }
            }
        }
        String dialogDesc = null;
        int bestCnt = 0;
        for (Map.Entry<String, Integer> e : retCounts.entrySet()) {
            if (e.getValue() > bestCnt) {
                bestCnt = e.getValue();
                dialogDesc = e.getKey();
            }
        }

        if (dialogDesc != null) {
            String alertField = scanner.findSingleField(builderDesc, false, dialogDesc);
            if (alertField != null) {
                ctx.addField("AlertDialog$Builder", "alertDialog", alertField);
            }
        }

        // getDismissRunnable: () -> Ljava/lang/Runnable;
        String dismissRun = scanner.findSingleMethod(builderDesc, false, "Ljava/lang/Runnable;");
        if (dismissRun != null) {
            ctx.addMethod("AlertDialog$Builder", "getDismissRunnable", dismissRun);
        }

        // setView(View) -> V or Self
        for (DexScanner.MethodInfo m : methods) {
            if (!m.isStatic && m.paramDescs.length == 1 && "Landroid/view/View;".equals(m.paramDescs[0])
                    && ("V".equals(m.returnDesc) || builderDesc.equals(m.returnDesc))) {
                ctx.addMethod("AlertDialog$Builder", "setView", m.name);
                break;
            }
        }

        if (dialogDesc == null) dialogDesc = "Lorg/telegram/ui/ActionBar/AlertDialog;";
        List<DexScanner.MethodInfo> dialogMethods = scanner.getMethods(dialogDesc);

        // OnButtonClickListener from (String/CharSequence, ?) -> V or Self
        String listenerDesc = null;
        String negBtn = null, neuBtn = null, posBtn = null;
        List<DexScanner.MethodInfo> unresolvedBtns = new ArrayList<>();
        for (DexScanner.MethodInfo m : methods) {
            if (!m.isStatic && m.paramDescs.length == 2
                    && ("Ljava/lang/String;".equals(m.paramDescs[0]) || "Ljava/lang/CharSequence;".equals(m.paramDescs[0]))) {
                String cand = m.paramDescs[1];
                boolean listenerOk = cand.startsWith("Lorg/telegram/ui/ActionBar/");
                if (!listenerOk && cand.startsWith("L") && !cand.startsWith("Ljava/") && !cand.startsWith("Landroid/")) {
                    List<DexScanner.MethodInfo> lms = scanner.getMethods(cand);
                    if (lms.size() <= 2) {
                        for (DexScanner.MethodInfo lm : lms) {
                            if (!lm.isStatic && "V".equals(lm.returnDesc) && lm.paramDescs.length == 2 && "I".equals(lm.paramDescs[1])) {
                                listenerOk = true;
                                break;
                            }
                        }
                    }
                }
                if (listenerOk) {
                    listenerDesc = cand;
                    if (m.containsConstInt(-1)) posBtn = m.name;
                    else if (m.containsConstInt(-2)) negBtn = m.name;
                    else if (m.containsConstInt(-3)) neuBtn = m.name;
                    else unresolvedBtns.add(m);
                }
            }
        }
        if (!unresolvedBtns.isEmpty() && listenerDesc != null) {
            // In stripped builds (e.g. Cherrygram), button constants live in AlertDialog's click handlers
            Map<String, Integer> listenerFieldBtnCode = new HashMap<>();
            for (DexScanner.MethodInfo dm : dialogMethods) {
                if (dm.isStatic || dm.codeOff <= 0) continue;
                int code = dm.containsConstInt(-1) && !dm.containsConstInt(-2) ? -1
                        : (dm.containsConstInt(-2) && !dm.containsConstInt(-1) ? -2
                        : (dm.containsConstInt(-3) ? -3 : 0));
                if (code == 0) continue;
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(dialogDesc, dm.name, dm.paramDescs, dialogDesc)) {
                    if (listenerDesc.equals(rf.typeDesc)) {
                        listenerFieldBtnCode.putIfAbsent(rf.name, code);
                    }
                }
            }
            List<DexScanner.MethodInfo> remaining = new ArrayList<>();
            for (DexScanner.MethodInfo m : unresolvedBtns) {
                boolean matched = false;
                for (String wf : MappingContext.collectWrittenDialogFields(scanner, builderDesc, dialogDesc, m)) {
                    Integer code = listenerFieldBtnCode.get(wf);
                    if (code == null) continue;
                    if (code == -1 && posBtn == null) { posBtn = m.name; matched = true; break; }
                    if (code == -2 && negBtn == null) { negBtn = m.name; matched = true; break; }
                    if (code == -3 && neuBtn == null) { neuBtn = m.name; matched = true; break; }
                }
                if (!matched) remaining.add(m);
            }
            for (DexScanner.MethodInfo m : remaining) {
                if ("Ljava/lang/CharSequence;".equals(m.paramDescs[0]) && posBtn == null) posBtn = m.name;
                else if (negBtn == null) negBtn = m.name;
                else if (neuBtn == null) neuBtn = m.name;
            }
        }
        if (negBtn != null) ctx.addMethod("AlertDialog$Builder", "setNegativeButton", negBtn);
        if (neuBtn != null) ctx.addMethod("AlertDialog$Builder", "setNeutralButton", neuBtn);
        if (posBtn != null) ctx.addMethod("AlertDialog$Builder", "setPositiveButton", posBtn);

        if (listenerDesc != null) {
            ctx.addClass(ClassNames.ALERT_DIALOG_BUTTON_CLICK, listenerDesc);
            for (DexScanner.MethodInfo lm : scanner.getMethods(listenerDesc)) {
                if (!lm.isStatic && lm.paramDescs.length == 2 && "I".equals(lm.paramDescs[1])) {
                    ctx.addMethod("AlertDialog$OnButtonClickListener", "onClick", lm.name);
                    break;
                }
            }
        }

        // setTitle / setMessage: match AlertDialog$Builder (CharSequence) against AlertDialog's title and message fields
        String titleField = null;
        String messageField = null;
        for (DexScanner.MethodInfo dm : dialogMethods) {
            if (!dm.isStatic && dm.paramDescs.length == 1
                    && "Ljava/lang/CharSequence;".equals(dm.paramDescs[0])
                    && "setTitle".equals(dm.name)) {
                for (DexScanner.FieldInfo f : scanner.getWrittenFieldsInMethod(dialogDesc, dm.name, dm.paramDescs, dialogDesc)) {
                    if (!f.isStatic && "Ljava/lang/CharSequence;".equals(f.typeDesc)) {
                        titleField = f.name;
                        break;
                    }
                }
                break;
            }
        }
        for (DexScanner.MethodInfo dm : dialogMethods) {
            if (!dm.isStatic && "V".equals(dm.returnDesc) && dm.paramDescs.length == 1
                    && "Ljava/lang/CharSequence;".equals(dm.paramDescs[0])
                    && !"setTitle".equals(dm.name)) {
                for (DexScanner.FieldInfo f : scanner.getWrittenFieldsInMethod(dialogDesc, dm.name, dm.paramDescs, dialogDesc)) {
                    if (!f.isStatic && "Ljava/lang/CharSequence;".equals(f.typeDesc) && !f.name.equals(titleField)) {
                        if ("setMessage".equals(dm.name) || messageField == null) {
                            messageField = f.name;
                        }
                        if ("setMessage".equals(dm.name)) break;
                    }
                }
            }
        }

        String titleMethod = null, msgMethod = null;
        String cs1 = null, cs2 = null;
        for (DexScanner.MethodInfo m : methods) {
            if (!m.isStatic && ("V".equals(m.returnDesc) || builderDesc.equals(m.returnDesc))
                    && m.paramDescs.length == 1 && "Ljava/lang/CharSequence;".equals(m.paramDescs[0])) {
                if ("setTitle".equals(m.name)) titleMethod = m.name;
                else if ("setMessage".equals(m.name)) msgMethod = m.name;
                else {
                    Set<String> written = MappingContext.collectWrittenDialogFields(scanner, builderDesc, dialogDesc, m);
                    if (titleField != null && written.contains(titleField) && titleMethod == null) {
                        titleMethod = m.name;
                    } else if (messageField != null && written.contains(messageField) && msgMethod == null) {
                        msgMethod = m.name;
                    } else if (cs1 == null) {
                        cs1 = m.name;
                    } else if (cs2 == null) {
                        cs2 = m.name;
                    }
                }
            }
        }
        if (msgMethod == null) {
            msgMethod = (cs1 != null && !cs1.equals(titleMethod)) ? cs1 : cs2;
        }
        if (titleMethod == null) {
            titleMethod = (cs2 != null && !cs2.equals(msgMethod)) ? cs2 : (cs1 != null && !cs1.equals(msgMethod) ? cs1 : null);
        }
        if (msgMethod != null) ctx.addMethod("AlertDialog$Builder", "setMessage", msgMethod);
        if (titleMethod != null) ctx.addMethod("AlertDialog$Builder", "setTitle", titleMethod);

        // create() and show(): () -> Dialog (create is smaller than show)
        if (dialogDesc != null) {
            List<DexScanner.MethodInfo> dlgMeths = new ArrayList<>();
            for (DexScanner.MethodInfo m : methods) {
                if (!m.isStatic && dialogDesc.equals(m.returnDesc) && m.paramDescs.length == 0) {
                    dlgMeths.add(m);
                }
            }
            if (dlgMeths.size() >= 2) {
                dlgMeths.sort((a, b) -> Integer.compare(a.getInsnsSize(), b.getInsnsSize()));
                ctx.addMethod("AlertDialog$Builder", "create", dlgMeths.get(0).name);
                ctx.addMethod("AlertDialog$Builder", "show", dlgMeths.get(dlgMeths.size() - 1).name);
            } else if (dlgMeths.size() == 1) {
                DexScanner.MethodInfo only = dlgMeths.get(0);
                boolean callsShow = false;
                for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(
                        builderDesc, only.name, new String[0], dialogDesc)) {
                    if ("show".equals(mr.name) && mr.paramDescs.length == 0) {
                        callsShow = true;
                        break;
                    }
                }
                ctx.addMethod("AlertDialog$Builder", callsShow ? "show" : "create", only.name);
            }
        }
    }

    static void resolveDialogsActivityDownloads(MappingContext ctx, DexScanner scanner, String dialogsActDesc, String updateProxyName) {
        if (dialogsActDesc == null) return;
        if (updateProxyName != null) {
            boolean foundVis = false;
            for (DexScanner.MethodInfo m : scanner.getMethods(dialogsActDesc)) {
                if (!updateProxyName.equals(m.name) || m.isStatic || !"V".equals(m.returnDesc)) continue;
                for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(
                        dialogsActDesc, m.name, m.paramDescs, dialogsActDesc)) {
                    if (!"V".equals(mr.returnDesc) || mr.paramDescs.length != 0) continue;
                    boolean callsAnimVis = false;
                    for (DexScanner.MethodRef cmr : scanner.getCalledMethodsInMethod(
                            dialogsActDesc, mr.name, new String[0], null)) {
                        if ("V".equals(cmr.returnDesc) && cmr.paramDescs.length == 2
                                && "Landroid/view/View;".equals(cmr.paramDescs[0])
                                && "F".equals(cmr.paramDescs[1])) {
                            callsAnimVis = true;
                            break;
                        }
                    }
                    if (!callsAnimVis) continue;
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                            dialogsActDesc, mr.name, new String[0], dialogsActDesc)) {
                        if ("Z".equals(rf.typeDesc)) {
                            ctx.addMethod("DialogsActivity", "checkUi_itemDownloadsVisibility", mr.name);
                            ctx.addField("DialogsActivity", "downloadsItemVisible", rf.name);
                            foundVis = true;
                            break;
                        }
                    }
                    if (foundVis) break;
                }
                if (foundVis) break;
            }
        }

        String dpiDesc = null;
        for (DexScanner.FieldInfo f : scanner.getFields(dialogsActDesc)) {
            if (f.isStatic || f.typeDesc.startsWith("Landroid/")) continue;
            if (!scanner.isSubclassOf(f.typeDesc, "Landroid/view/View;")) continue;
            int paints = 0, floats = 0, arrLists = 0, bools = 0;
            for (DexScanner.FieldInfo df : scanner.getFields(f.typeDesc)) {
                if (df.isStatic) continue;
                if ("Landroid/graphics/Paint;".equals(df.typeDesc)) paints++;
                else if ("F".equals(df.typeDesc)) floats++;
                else if ("Ljava/util/ArrayList;".equals(df.typeDesc)) arrLists++;
                else if ("Z".equals(df.typeDesc)) bools++;
            }
            if (paints >= 2 && floats >= 3 && arrLists >= 1 && bools >= 2) {
                dpiDesc = f.typeDesc;
                ctx.addClass(ClassNames.DOWNLOAD_PROGRESS_ICON, dpiDesc);
                ctx.addField("DialogsActivity", "downloadProgressIcon", f.name);
                break;
            }
        }
        if (dpiDesc == null) return;

        String wasDrawn = null;
        for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                dpiDesc, "setAlpha", new String[]{"F"}, dpiDesc)) {
            if ("Z".equals(wf.typeDesc)) {
                wasDrawn = wf.name;
                break;
            }
        }

        String showCompletedField = null;
        String currentProgressField = null;
        for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                dpiDesc, "onDraw", new String[]{"Landroid/graphics/Canvas;"}, dpiDesc)) {
            if ("Z".equals(wf.typeDesc) && !wf.name.equals(wasDrawn)) {
                showCompletedField = wf.name;
            } else if ("F".equals(wf.typeDesc)) {
                currentProgressField = wf.name;
            }
        }

        String updListeners = null;
        String progressField = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(dpiDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
            boolean callsClear = false;
            for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(
                    dpiDesc, m.name, m.paramDescs, "Ljava/util/ArrayList;")) {
                if ("clear".equals(mr.name)) {
                    callsClear = true;
                    break;
                }
            }
            if (!callsClear) continue;
            List<String> writtenFloats = new ArrayList<>();
            for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                    dpiDesc, m.name, m.paramDescs, dpiDesc)) {
                if ("F".equals(wf.typeDesc)) {
                    writtenFloats.add(wf.name);
                }
            }
            if (writtenFloats.size() >= 2) {
                updListeners = m.name;
                for (String fn : writtenFloats) {
                    if (!fn.equals(currentProgressField)) {
                        progressField = fn;
                        break;
                    }
                }
                break;
            }
        }

        String currentListeners = null;
        for (DexScanner.FieldInfo df : scanner.getFields(dpiDesc)) {
            if (!df.isStatic && "Ljava/util/ArrayList;".equals(df.typeDesc)) {
                currentListeners = df.name;
                break;
            }
        }

        if (updListeners != null) ctx.addMethod("DownloadProgressIcon", "updateDownloadingListeners", updListeners);
        if (currentListeners != null) ctx.addField("DownloadProgressIcon", "currentListeners", currentListeners);
        if (progressField != null) ctx.addField("DownloadProgressIcon", "progress", progressField);
        if (currentProgressField != null) ctx.addField("DownloadProgressIcon", "currentProgress", currentProgressField);
        if (showCompletedField != null) ctx.addField("DownloadProgressIcon", "showCompletedIcon", showCompletedField);
    }

    static void resolveDialogsActivityProxy(MappingContext ctx, DexScanner scanner, String baseFragmentDesc, String actionBarDesc, String chatActDesc) {
        String proxyListDesc = "Lorg/telegram/ui/ProxyListActivity;";
        if (MappingContext.hasClass(scanner, proxyListDesc)) {
            ctx.addClass(ClassNames.PROXY_LIST_ACTIVITY, proxyListDesc);
            resolveProxyListActivity(ctx, scanner, proxyListDesc);
        }

        String filterTabsDesc = "Lorg/telegram/ui/Components/FilterTabsView;";
        if (!MappingContext.hasClass(scanner, filterTabsDesc)) {
            DexScanner.ClassPredicate ftPred = (desc, fields, methods) -> {
                if (!scanner.isSubclassOf(desc, "Landroid/widget/FrameLayout;")) return false;
                boolean hasSetEditing = false;
                boolean hasTabId = false;
                for (DexScanner.MethodInfo m : methods) {
                    if (!m.isStatic && "setIsEditing".equals(m.name)
                            && m.paramDescs.length == 1 && "Z".equals(m.paramDescs[0])) {
                        hasSetEditing = true;
                    } else if (!m.isStatic && m.paramDescs.length == 0
                            && ("getDefaultTabId".equals(m.name)
                                || "getFirstTabId".equals(m.name)
                                || "getCurrentTabId".equals(m.name))) {
                        hasTabId = true;
                    }
                }
                return hasSetEditing && hasTabId;
            };
            filterTabsDesc = scanner.findClassByPredicate(null, ftPred);
        }
        if (filterTabsDesc != null && MappingContext.hasClass(scanner, filterTabsDesc)) {
            ctx.addClass(ClassNames.FILTER_TABS_VIEW, filterTabsDesc);
        }

        String dialogsActDesc = MappingContext.findClassByStringsWithFallback(
                scanner, "Lorg/telegram/ui/", baseFragmentDesc, "dialogsType", "proxy_enabled");
        if (dialogsActDesc == null) {
            dialogsActDesc = MappingContext.findClassByStringsWithFallback(
                    scanner, "Lorg/telegram/ui/", null, "dialogsType", "proxy_enabled");
        }
        if (dialogsActDesc == null && !scanner.getMethods("Lorg/telegram/ui/DialogsActivity;").isEmpty()) {
            dialogsActDesc = "Lorg/telegram/ui/DialogsActivity;";
        }
        if (dialogsActDesc == null) return;
        ctx.addClass(ClassNames.DIALOGS_ACTIVITY, dialogsActDesc);

        String dialogsCreateView = scanner.findSingleMethod(
                dialogsActDesc, false, "Landroid/view/View;", "Landroid/content/Context;");
        if (dialogsCreateView != null) {
            ctx.addMethod("DialogsActivity", "createView", dialogsCreateView);
        }

        if (actionBarDesc == null || scanner.getMethods(actionBarDesc).isEmpty()) {
            String rawActionBar = "Lorg/telegram/ui/ActionBar/ActionBar;";
            if (!scanner.getMethods(rawActionBar).isEmpty()) {
                actionBarDesc = rawActionBar;
            }
        }

        // Locate updateProxyButton fallback (takes boolean(s) and uses "proxy_enabled"), e.g. when setConnected is inlined
        DexScanner.MethodInfo proxyUpdateFallback = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(dialogsActDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc)) continue;
            if (m.paramDescs.length < 1 || m.paramDescs.length > 2) continue;
            boolean allBool = true;
            for (String p : m.paramDescs) {
                if (!"Z".equals(p)) {
                    allBool = false;
                    break;
                }
            }
            if (allBool && m.usesString("proxy_enabled")) {
                if (proxyUpdateFallback == null || m.paramDescs.length == 2) {
                    proxyUpdateFallback = m;
                }
            }
        }

        Set<String> updateReadFields = new HashSet<>();
        Set<String> updateWrittenOwners = new HashSet<>();
        if (proxyUpdateFallback != null) {
            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                    dialogsActDesc, proxyUpdateFallback.name, proxyUpdateFallback.paramDescs, dialogsActDesc)) {
                updateReadFields.add(rf.name);
            }
            updateWrittenOwners.addAll(scanner.getWrittenFieldsGroupedByOwner(
                    dialogsActDesc, proxyUpdateFallback.name, proxyUpdateFallback.paramDescs).keySet());
        }

        String proxyDrawableDesc = null;
        String proxyDrawableFieldName = null;
        String setConnectedName = null;
        List<DexScanner.FieldInfo> daFields = scanner.getFields(dialogsActDesc);
        for (DexScanner.FieldInfo f : daFields) {
            if (f.isStatic || f.typeDesc.startsWith("Landroid/")) continue;
            if (!scanner.isSubclassOf(f.typeDesc, "Landroid/graphics/drawable/Drawable;")) continue;
            String setConn = scanner.findSingleMethod(f.typeDesc, false, "V", "Z", "Z", "Z");
            if (setConn != null) {
                boolean betterMatch = updateReadFields.contains(f.name) || updateWrittenOwners.contains(f.typeDesc);
                if (proxyDrawableDesc == null || betterMatch) {
                    proxyDrawableDesc = f.typeDesc;
                    proxyDrawableFieldName = f.name;
                    setConnectedName = setConn;
                    if (betterMatch) break;
                }
            }
        }

        // Pass 2: R8 may inline ProxyDrawable#setConnected(Z,Z,Z) (e.g. Nagram); identify ProxyDrawable by (Drawable)V + <=10 methods
        if (proxyDrawableDesc == null) {
            for (DexScanner.FieldInfo f : daFields) {
                if (f.isStatic || f.typeDesc.startsWith("Landroid/")) continue;
                if (!scanner.isSubclassOf(f.typeDesc, "Landroid/graphics/drawable/Drawable;")) continue;
                boolean hasDrawableSetter = false;
                int nonCtorInstanceMethods = 0;
                for (DexScanner.MethodInfo pm : scanner.getMethods(f.typeDesc)) {
                    if (pm.isStatic || pm.name.startsWith("<")) continue;
                    nonCtorInstanceMethods++;
                    if ("V".equals(pm.returnDesc) && pm.paramDescs.length == 1
                            && "Landroid/graphics/drawable/Drawable;".equals(pm.paramDescs[0])) {
                        hasDrawableSetter = true;
                    }
                }
                if (hasDrawableSetter && nonCtorInstanceMethods <= 10) {
                    boolean betterMatch = updateReadFields.contains(f.name) || updateWrittenOwners.contains(f.typeDesc);
                    if (proxyDrawableDesc == null || betterMatch) {
                        proxyDrawableDesc = f.typeDesc;
                        proxyDrawableFieldName = f.name;
                        if (betterMatch) break;
                    }
                }
            }
        }

        if (proxyDrawableDesc != null && proxyDrawableFieldName != null) {
            ctx.addClass(ClassNames.PROXY_DRAWABLE, proxyDrawableDesc);
            ctx.addField("DialogsActivity", "proxyDrawable", proxyDrawableFieldName);
            if (setConnectedName != null) {
                ctx.addMethod("ProxyDrawable", "setConnected", setConnectedName);
            }
        }

        String menuItemDesc = null;
        if (actionBarDesc != null) {
            String createViewTarget = dialogsCreateView != null ? dialogsCreateView : "createView";
            for (int pass = 0; pass < 2 && menuItemDesc == null; pass++) {
                boolean requireActionBarPkg = (pass == 0);
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                        dialogsActDesc, createViewTarget, new String[]{"Landroid/content/Context;"}, actionBarDesc)) {
                    if (ref.paramDescs.length != 0 || ref.returnDesc == null) {
                        continue;
                    }
                    boolean menuPkgOk = requireActionBarPkg
                            ? ref.returnDesc.startsWith("Lorg/telegram/ui/ActionBar/")
                            : (ref.returnDesc.startsWith("L")
                                && !ref.returnDesc.startsWith("Landroid/") && !ref.returnDesc.startsWith("Ljava/"));
                    if (!menuPkgOk || !scanner.isSubclassOf(ref.returnDesc, "Landroid/widget/LinearLayout;")) {
                        continue;
                    }
                    for (DexScanner.MethodInfo m : scanner.getMethods(ref.returnDesc)) {
                        if (!m.isStatic && m.paramDescs.length == 2
                                && "I".equals(m.paramDescs[0])
                                && "Landroid/graphics/drawable/Drawable;".equals(m.paramDescs[1])
                                && m.returnDesc != null) {
                            boolean itemPkgOk = requireActionBarPkg
                                    ? m.returnDesc.startsWith("Lorg/telegram/ui/ActionBar/")
                                    : (m.returnDesc.startsWith("L")
                                        && !m.returnDesc.startsWith("Landroid/") && !m.returnDesc.startsWith("Ljava/")
                                        && (scanner.isSubclassOf(m.returnDesc, "Landroid/widget/FrameLayout;")
                                            || scanner.isSubclassOf(m.returnDesc, "Landroid/view/View;")));
                            if (itemPkgOk) {
                                ctx.addMethod("ActionBar", "createMenu", ref.name);
                                ctx.addClass(ClassNames.ACTION_BAR_MENU, ref.returnDesc);
                                ctx.addMethod("ActionBarMenu", "addItemDrawable", m.name);
                                menuItemDesc = m.returnDesc;
                                break;
                            }
                        }
                    }
                    if (menuItemDesc != null) break;
                }
            }
        }
        if (menuItemDesc != null) {
            ctx.addClass("org.telegram.ui.ActionBar.ActionBarMenuItem", menuItemDesc);
            String lazilyAddSubItem = null;
            String addSubItem = null;
            for (DexScanner.MethodInfo mm : scanner.getMethods(menuItemDesc)) {
                if (mm.isStatic || mm.paramDescs.length != 3) continue;
                if (!"I".equals(mm.paramDescs[0]) || !"I".equals(mm.paramDescs[1])) continue;
                if (!"Ljava/lang/CharSequence;".equals(mm.paramDescs[2]) && !"Ljava/lang/String;".equals(mm.paramDescs[2])) continue;
                String retSup = scanner.getSuperClass(mm.returnDesc);
                if ("Ljava/lang/Object;".equals(retSup)) {
                    if ("lazilyAddSubItem".equals(mm.name) || lazilyAddSubItem == null) {
                        lazilyAddSubItem = mm.name;
                    }
                } else if (!"V".equals(mm.returnDesc)) {
                    if ("addSubItem".equals(mm.name) || addSubItem == null) {
                        addSubItem = mm.name;
                    }
                }
            }
            if (lazilyAddSubItem != null) ctx.addMethod("ActionBarMenuItem", "lazilyAddSubItem", lazilyAddSubItem);
            if (addSubItem != null) ctx.addMethod("ActionBarMenuItem", "addSubItem", addSubItem);
            if (chatActDesc != null) {
                String headerFld = null;
                if (MappingContext.hasFieldNamed(scanner, chatActDesc, "headerItem")) {
                    headerFld = "headerItem";
                } else {
                    String chatCreateView = ctx.methodMap.getOrDefault("ChatActivity#createView", "createView");
                    Map<String, Integer> readCounts = new LinkedHashMap<>();
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                            chatActDesc, chatCreateView, new String[]{"Landroid/content/Context;"}, chatActDesc)) {
                        if (menuItemDesc.equals(rf.typeDesc)) {
                            readCounts.put(rf.name, readCounts.getOrDefault(rf.name, 0) + 1);
                        }
                    }
                    int bestCount = 0;
                    for (Map.Entry<String, Integer> e : readCounts.entrySet()) {
                        if (e.getValue() > bestCount) {
                            bestCount = e.getValue();
                            headerFld = e.getKey();
                        }
                    }
                    if (headerFld == null) {
                        for (DexScanner.FieldInfo f : scanner.getFields(chatActDesc)) {
                            if (!f.isStatic && menuItemDesc.equals(f.typeDesc)) {
                                headerFld = f.name;
                                break;
                            }
                        }
                    }
                }
                if (headerFld != null) ctx.addField("ChatActivity", "headerItem", headerFld);
            }
        }

        boolean resolvedUpdateProxy = false;
        if (proxyDrawableDesc != null && setConnectedName != null) {
            for (DexScanner.MethodInfo m : scanner.getMethods(dialogsActDesc)) {
                if (m.isStatic || !"V".equals(m.returnDesc)) continue;
                boolean callsSetConn = false;
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                        dialogsActDesc, m.name, m.paramDescs, proxyDrawableDesc)) {
                    if (setConnectedName.equals(ref.name)) {
                        callsSetConn = true;
                        break;
                    }
                }
                if (callsSetConn) {
                    ctx.addMethod("DialogsActivity", "updateProxyButton", m.name);
                    resolvedUpdateProxy = true;
                    break;
                }
            }
        }
        if (!resolvedUpdateProxy && proxyUpdateFallback != null) {
            ctx.addMethod("DialogsActivity", "updateProxyButton", proxyUpdateFallback.name);
        }
        resolveDialogsActivityDownloads(ctx, scanner, dialogsActDesc, ctx.methodMap.get("DialogsActivity#updateProxyButton"));

        String overflowItemName = null;
        String updateHeaderVisName = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(dialogsActDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
            int selfVoidCalls = 0;
            boolean callsAlphaHelper = false;
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    dialogsActDesc, m.name, m.paramDescs, null)) {
                if (dialogsActDesc.equals(ref.ownerDesc) && ref.paramDescs.length == 0 && "V".equals(ref.returnDesc)) {
                    selfVoidCalls++;
                } else if (ref.paramDescs.length == 2
                        && "Landroid/view/View;".equals(ref.paramDescs[0])
                        && "F".equals(ref.paramDescs[1])
                        && "V".equals(ref.returnDesc)) {
                    callsAlphaHelper = true;
                }
            }
            if (callsAlphaHelper && selfVoidCalls >= 3) {
                updateHeaderVisName = m.name;
                ctx.addMethod("DialogsActivity", "updateHeaderVisibility", m.name);
                if (menuItemDesc != null) {
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                            dialogsActDesc, m.name, m.paramDescs, dialogsActDesc)) {
                        if (menuItemDesc.equals(rf.typeDesc)) {
                            overflowItemName = rf.name;
                            ctx.addField("DialogsActivity", "overflowItem", rf.name);
                            break;
                        }
                    }
                }
                break;
            }
        }

        String showMenuName = scanner.findMethodByString(dialogsActDesc, "proxy_enabled", false, "V");
        if (showMenuName == null) {
            int bestAddCalls = 1;
            for (DexScanner.MethodInfo m : scanner.getMethods(dialogsActDesc)) {
                if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
                int addCalls = 0;
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                        dialogsActDesc, m.name, m.paramDescs, null)) {
                    if (ref.ownerDesc.startsWith("L")
                            && !ref.ownerDesc.startsWith("Ljava/") && !ref.ownerDesc.startsWith("Landroid/")
                            && ("V".equals(ref.returnDesc) || ref.ownerDesc.equals(ref.returnDesc))
                            && isItemOptionsIconAddParams(ref.paramDescs)) {
                        addCalls++;
                    }
                }
                if (addCalls > bestAddCalls) {
                    bestAddCalls = addCalls;
                    showMenuName = m.name;
                }
            }
        }
        String itemOptionsDesc = null;
        if (showMenuName != null) {
            ctx.addMethod("DialogsActivity", "showOverflowMenu", showMenuName);
            String[] noParams = new String[0];
            String addViewName = null;
            String subItemDesc = null;
            String subItemFieldName = null;
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    dialogsActDesc, showMenuName, noParams, null)) {
                if (ref.ownerDesc.startsWith("Lorg/telegram/ui/Components/")
                        && ("V".equals(ref.returnDesc) || ref.ownerDesc.equals(ref.returnDesc))
                        && ref.paramDescs.length == 1
                        && ref.paramDescs[0].startsWith("Lorg/telegram/ui/ActionBar/")) {
                    itemOptionsDesc = ref.ownerDesc;
                    addViewName = ref.name;
                    subItemDesc = ref.paramDescs[0];
                    ctx.addClass(ClassNames.ITEM_OPTIONS, itemOptionsDesc);
                    ctx.addMethod("ItemOptions", "addViewSubItem", addViewName);
                    break;
                }
            }
            if (itemOptionsDesc == null) {
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                        dialogsActDesc, showMenuName, noParams, null)) {
                    if (ref.ownerDesc.startsWith("L")
                            && !ref.ownerDesc.startsWith("Ljava/") && !ref.ownerDesc.startsWith("Landroid/")
                            && ("V".equals(ref.returnDesc) || ref.ownerDesc.equals(ref.returnDesc))
                            && isItemOptionsIconAddParams(ref.paramDescs)) {
                        itemOptionsDesc = ref.ownerDesc;
                        ctx.addClass(ClassNames.ITEM_OPTIONS, itemOptionsDesc);
                        break;
                    }
                }
            }
            if (itemOptionsDesc != null && addViewName == null) {
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                        dialogsActDesc, showMenuName, noParams, itemOptionsDesc)) {
                    if (("V".equals(ref.returnDesc) || itemOptionsDesc.equals(ref.returnDesc))
                            && ref.paramDescs.length == 1
                            && ref.paramDescs[0].startsWith("L")
                            && !ref.paramDescs[0].startsWith("Ljava/")
                            && !ref.paramDescs[0].startsWith("Landroid/")
                            && scanner.isSubclassOf(ref.paramDescs[0], "Landroid/widget/FrameLayout;")) {
                        addViewName = ref.name;
                        subItemDesc = ref.paramDescs[0];
                        ctx.addMethod("ItemOptions", "addViewSubItem", addViewName);
                        break;
                    }
                }
            }
            if (itemOptionsDesc != null) {
                String addIconName = resolveItemOptionsAddIconMethod(scanner, itemOptionsDesc);
                if (addIconName != null) {
                    ctx.addMethod("ItemOptions", "addIconItem", addIconName);
                }
            }
            if (subItemDesc != null) {
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                        dialogsActDesc, showMenuName, noParams, dialogsActDesc)) {
                    if (subItemDesc.equals(rf.typeDesc)) {
                        subItemFieldName = rf.name;
                        ctx.addField("DialogsActivity", "proxySubItem", rf.name);
                        break;
                    }
                }
            }
            if (overflowItemName == null) {
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                        dialogsActDesc, showMenuName, noParams, dialogsActDesc)) {
                    boolean typeMatch = (menuItemDesc != null && menuItemDesc.equals(rf.typeDesc))
                            || (menuItemDesc == null
                                && rf.typeDesc.startsWith("L")
                                && !rf.typeDesc.startsWith("Ljava/") && !rf.typeDesc.startsWith("Landroid/")
                                && !rf.typeDesc.startsWith("[")
                                && !rf.name.equals(subItemFieldName)
                                && (subItemDesc == null || !subItemDesc.equals(rf.typeDesc)));
                    if (typeMatch) {
                        overflowItemName = rf.name;
                        ctx.addField("DialogsActivity", "overflowItem", overflowItemName);
                        break;
                    }
                }
            }
            if (itemOptionsDesc != null) {
                List<DexScanner.MethodRef> optCalls = scanner.getCalledMethodsInMethod(
                        dialogsActDesc, showMenuName, noParams, itemOptionsDesc);
                if (addViewName != null) {
                    int addIdx = -1;
                    for (int i = 0; i < optCalls.size(); i++) {
                        DexScanner.MethodRef c = optCalls.get(i);
                        if (addViewName.equals(c.name) && c.paramDescs.length == 1) {
                            addIdx = i;
                            break;
                        }
                    }
                    if (addIdx >= 0) {
                        String addGapName = null;
                        for (int i = addIdx - 1; i >= 0; i--) {
                            DexScanner.MethodRef c = optCalls.get(i);
                            if (c.paramDescs.length == 0
                                    && ("V".equals(c.returnDesc) || itemOptionsDesc.equals(c.returnDesc))) {
                                addGapName = c.name;
                                ctx.addMethod("ItemOptions", "addGap", addGapName);
                                break;
                            }
                        }
                        for (int i = addIdx + 1; i < optCalls.size(); i++) {
                            DexScanner.MethodRef c = optCalls.get(i);
                            if (c.paramDescs.length == 0
                                    && (addGapName == null || !addGapName.equals(c.name))
                                    && ("V".equals(c.returnDesc) || itemOptionsDesc.equals(c.returnDesc))) {
                                ctx.addMethod("ItemOptions", "show", c.name);
                                break;
                            }
                        }
                    }
                } else {
                    String gapMethod = MappingContext.hasZeroArgMethodNamed(scanner, itemOptionsDesc, "addGap") ? "addGap" : null;
                    int firstAdd = -1;
                    int lastAdd = -1;
                    for (int i = 0; i < optCalls.size(); i++) {
                        DexScanner.MethodRef c = optCalls.get(i);
                        if (isItemOptionsIconAddParams(c.paramDescs)) {
                            if (firstAdd < 0) firstAdd = i;
                            lastAdd = i;
                        }
                    }
                    if (gapMethod == null && firstAdd >= 0 && lastAdd > firstAdd) {
                        for (int i = firstAdd + 1; i < lastAdd; i++) {
                            DexScanner.MethodRef c = optCalls.get(i);
                            if (c.paramDescs.length == 0
                                    && ("V".equals(c.returnDesc) || itemOptionsDesc.equals(c.returnDesc))) {
                                gapMethod = c.name;
                                break;
                            }
                        }
                    }
                    if (gapMethod != null) {
                        ctx.addMethod("ItemOptions", "addGap", gapMethod);
                    }
                    String showMethod = null;
                    if (MappingContext.hasZeroArgMethodNamed(scanner, itemOptionsDesc, "show")) {
                        showMethod = "show";
                    } else if (lastAdd >= 0) {
                        for (int i = lastAdd + 1; i < optCalls.size(); i++) {
                            DexScanner.MethodRef c = optCalls.get(i);
                            if (c.paramDescs.length == 0
                                    && ("V".equals(c.returnDesc) || itemOptionsDesc.equals(c.returnDesc))
                                    && (gapMethod == null || !gapMethod.equals(c.name))) {
                                showMethod = c.name;
                                break;
                            }
                        }
                    }
                    if (showMethod != null) {
                        ctx.addMethod("ItemOptions", "show", showMethod);
                    }
                }
            }
        }

        if (updateHeaderVisName == null && overflowItemName != null) {
            if (overflowItemName != null) {
                for (DexScanner.MethodInfo m : scanner.getMethods(dialogsActDesc)) {
                    if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
                    boolean readsOverflow = false;
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                            dialogsActDesc, m.name, m.paramDescs, dialogsActDesc)) {
                        if (overflowItemName.equals(rf.name)) {
                            readsOverflow = true;
                            break;
                        }
                    }
                    if (!readsOverflow) continue;
                    for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                            dialogsActDesc, m.name, m.paramDescs, null)) {
                        if (ref.paramDescs.length == 2
                                && "Landroid/view/View;".equals(ref.paramDescs[0])
                                && "F".equals(ref.paramDescs[1])
                                && "V".equals(ref.returnDesc)) {
                            ctx.addMethod("DialogsActivity", "updateHeaderVisibility", m.name);
                            updateHeaderVisName = m.name;
                            break;
                        }
                    }
                    if (updateHeaderVisName != null) break;
                }
            }
        }
    }

    static boolean isItemOptionsIconAddParams(String[] p) {
        if (p == null) return false;
        if (p.length == 3) {
            return "I".equals(p[0])
                    && "Ljava/lang/CharSequence;".equals(p[1])
                    && "Ljava/lang/Runnable;".equals(p[2]);
        }
        if (p.length == 4) {
            return "I".equals(p[0])
                    && "Ljava/lang/CharSequence;".equals(p[1])
                    && (("Ljava/lang/Runnable;".equals(p[2]) && "Z".equals(p[3]))
                        || ("Z".equals(p[2]) && "Ljava/lang/Runnable;".equals(p[3])));
        }
        return false;
    }

    static String resolveItemOptionsAddIconMethod(DexScanner scanner, String itemOptionsDesc) {
        String best4Arg = null;
        int best4Score = -1;
        for (DexScanner.MethodInfo m : scanner.getMethods(itemOptionsDesc)) {
            if (m.isStatic || !("V".equals(m.returnDesc) || itemOptionsDesc.equals(m.returnDesc))) {
                continue;
            }
            if (!isItemOptionsIconAddParams(m.paramDescs)) continue;
            if (m.paramDescs.length == 3) {
                return m.name;
            }
            if ("add".equals(m.name)) {
                return "add";
            }
            int staticReads = scanner.getReadStaticFieldsInMethod(
                    itemOptionsDesc, m.name, m.paramDescs, null).size();
            int score = staticReads * 1000 + m.getInsnsSize();
            if (score > best4Score) {
                best4Score = score;
                best4Arg = m.name;
            }
        }
        return best4Arg;
    }

    static void resolveMainTabs(MappingContext ctx, DexScanner scanner, String userConfigDesc) {
        String mainTabsDesc = MappingContext.findClassByStringsWithFallback(
                scanner, "Lorg/telegram/ui/", null, "askAboutContacts2", "my_profile");
        if (mainTabsDesc == null || "Lorg/telegram/ui/ContactsActivity;".equals(mainTabsDesc)) {
            mainTabsDesc = MappingContext.findClassByStringsWithFallback(
                    scanner, "Lorg/telegram/ui/", null, "askAboutContacts2", "SwitchAccountHint");
        }
        if ((mainTabsDesc == null || "Lorg/telegram/ui/ContactsActivity;".equals(mainTabsDesc))
                && !scanner.getMethods("Lorg/telegram/ui/MainTabsActivity;").isEmpty()) {
            mainTabsDesc = "Lorg/telegram/ui/MainTabsActivity;";
        }
        if (mainTabsDesc == null || "Lorg/telegram/ui/ContactsActivity;".equals(mainTabsDesc)) {
            return;
        }
        ctx.addClass(ClassNames.MAIN_TABS_ACTIVITY, mainTabsDesc);

        String tabsArrField = null;
        String wrapperField = null;
        String fadeViewField = null;
        String tabsViewField = null;
        String animLinearDesc = null;
        String setViewVisibleMethod = null;

        for (DexScanner.FieldInfo f : scanner.getFields(mainTabsDesc)) {
            if (f.isStatic) continue;
            if (tabsArrField == null && f.typeDesc.startsWith("[L") && !f.typeDesc.startsWith("[Ljava/")) {
                tabsArrField = f.name;
            }
            if (wrapperField == null && "Landroid/widget/FrameLayout;".equals(f.typeDesc)) {
                wrapperField = f.name;
            }
            if ("Landroid/view/View;".equals(f.typeDesc)) {
                if (fadeViewField == null) fadeViewField = f.name;
            }
            if (tabsViewField == null && f.typeDesc.startsWith("L")
                    && !f.typeDesc.startsWith("Ljava/") && !f.typeDesc.startsWith("Landroid/") && !f.typeDesc.startsWith("[")) {
                String sup = scanner.getSuperClass(f.typeDesc);
                if (sup != null && !"Ljava/lang/Object;".equals(sup)) {
                    String candidateVisible = null;
                    for (DexScanner.MethodInfo m : scanner.getMethods(sup)) {
                        if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 3
                                && "Landroid/view/View;".equals(m.paramDescs[0])
                                && "Z".equals(m.paramDescs[1]) && "Z".equals(m.paramDescs[2])) {
                            if ("setViewVisible".equals(m.name)) {
                                candidateVisible = m.name;
                                break;
                            }
                            if (candidateVisible == null) {
                                candidateVisible = m.name;
                            }
                        }
                    }
                    if (candidateVisible != null) {
                        tabsViewField = f.name;
                        animLinearDesc = sup;
                        setViewVisibleMethod = candidateVisible;
                    }
                }
            }
        }

        if (tabsArrField != null) ctx.addField("MainTabsActivity", "tabs", tabsArrField);
        if (wrapperField != null) ctx.addField("MainTabsActivity", "tabsViewWrapper", wrapperField);
        if (tabsViewField != null) ctx.addField("MainTabsActivity", "tabsView", tabsViewField);
        if (setViewVisibleMethod != null) ctx.addMethod("AnimatedLinearLayout", "setViewVisible", setViewVisibleMethod);

        String checkCallTabMethod = null;
        String[] checkCallTabParams = null;
        String selectTabMethod = null;
        String tabsPosMethod = null;
        String fadeViewMethod = null;

        for (DexScanner.MethodInfo m : scanner.getMethods(mainTabsDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc)) continue;
            if (checkCallTabMethod == null && m.paramDescs.length == 2
                    && "Z".equals(m.paramDescs[0]) && "Z".equals(m.paramDescs[1])
                    && !"prepareFragmentToSlide".equals(m.name) && setViewVisibleMethod != null) {
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(mainTabsDesc, m.name, m.paramDescs, null)) {
                    if (setViewVisibleMethod.equals(ref.name) && ref.paramDescs.length == 3
                            && (animLinearDesc.equals(ref.ownerDesc) || "Lorg/telegram/ui/Components/AnimatedLinearLayout;".equals(ref.ownerDesc))) {
                        checkCallTabMethod = m.name;
                        checkCallTabParams = m.paramDescs;
                        break;
                    }
                }
            } else if (selectTabMethod == null && m.paramDescs.length == 2
                    && "I".equals(m.paramDescs[0]) && "Z".equals(m.paramDescs[1])) {
                selectTabMethod = m.name;
            } else if (tabsPosMethod == null && m.paramDescs.length == 4
                    && "I".equals(m.paramDescs[0]) && "F".equals(m.paramDescs[1]) && "F".equals(m.paramDescs[2])) {
                List<String> selfVoidCalls = new ArrayList<>();
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(mainTabsDesc, m.name, m.paramDescs, mainTabsDesc)) {
                    if ("V".equals(ref.returnDesc) && ref.paramDescs.length == 0) {
                        selfVoidCalls.add(ref.name);
                    }
                }
                if (selfVoidCalls.size() >= 2) {
                    tabsPosMethod = selfVoidCalls.get(0);
                    fadeViewMethod = selfVoidCalls.get(1);
                } else if (selfVoidCalls.size() == 1) {
                    tabsPosMethod = selfVoidCalls.get(0);
                }
            }
        }

        if (fadeViewMethod != null) {
            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                    mainTabsDesc, fadeViewMethod, new String[0], mainTabsDesc)) {
                if ("Landroid/view/View;".equals(rf.typeDesc)
                        || (rf.typeDesc.startsWith("L") && !rf.typeDesc.startsWith("Ljava/") && !rf.typeDesc.startsWith("Landroid/")
                        && "Landroid/view/View;".equals(scanner.getSuperClass(rf.typeDesc)))) {
                    fadeViewField = rf.name;
                    break;
                }
            }
        }
        if (checkCallTabMethod == null && setViewVisibleMethod != null) {
            for (DexScanner.MethodInfo m : scanner.getMethods(mainTabsDesc)) {
                if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 1
                        || !"Z".equals(m.paramDescs[0])) {
                    continue;
                }
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(mainTabsDesc, m.name, m.paramDescs, null)) {
                    if (setViewVisibleMethod.equals(ref.name) && ref.paramDescs.length == 3
                            && (animLinearDesc.equals(ref.ownerDesc) || "Lorg/telegram/ui/Components/AnimatedLinearLayout;".equals(ref.ownerDesc))) {
                        checkCallTabMethod = m.name;
                        checkCallTabParams = m.paramDescs;
                        break;
                    }
                }
                if (checkCallTabMethod != null) break;
            }
        }
        if (checkCallTabMethod != null && checkCallTabParams != null && setViewVisibleMethod != null) {
            int setVisCalls = 0;
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(mainTabsDesc, checkCallTabMethod, checkCallTabParams, null)) {
                if (setViewVisibleMethod.equals(ref.name) && ref.paramDescs.length == 3
                        && (animLinearDesc.equals(ref.ownerDesc) || "Lorg/telegram/ui/Components/AnimatedLinearLayout;".equals(ref.ownerDesc))) {
                    setVisCalls++;
                }
            }
            if (setVisCalls >= 4) {
                List<String> uniqZFields = new ArrayList<>();
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                        mainTabsDesc, checkCallTabMethod, checkCallTabParams, mainTabsDesc)) {
                    if ("Z".equals(rf.typeDesc) && !uniqZFields.contains(rf.name)) {
                        uniqZFields.add(rf.name);
                    }
                }
                if (uniqZFields.size() >= 2) {
                    ctx.addField("MainTabsActivity", "showFeedTab", uniqZFields.get(0));
                    ctx.addField("MainTabsActivity", "showCallsTab", uniqZFields.get(1));
                }
            }
        }
        if (fadeViewField == null) {
            for (DexScanner.FieldInfo f : scanner.getFields(mainTabsDesc)) {
                if (!f.isStatic && f.typeDesc.startsWith("L") && !f.typeDesc.startsWith("Ljava/") && !f.typeDesc.startsWith("Landroid/")
                        && "Landroid/view/View;".equals(scanner.getSuperClass(f.typeDesc))) {
                    fadeViewField = f.name;
                    break;
                }
            }
        }

        if (fadeViewField != null) ctx.addField("MainTabsActivity", "fadeView", fadeViewField);
        if (checkCallTabMethod != null) ctx.addMethod("MainTabsActivity", "checkUi_callTabVisible", checkCallTabMethod);
        if (selectTabMethod != null) {
            ctx.addMethod("MainTabsActivity", "selectTab", selectTabMethod);
            String indexToPosMethod = resolveMainTabsIndexToPosition(scanner, mainTabsDesc, selectTabMethod);
            if (indexToPosMethod != null) {
                ctx.addMethod("MainTabsActivity", "indexToPosition", indexToPosMethod);
            }
        }
        if (tabsPosMethod != null) ctx.addMethod("MainTabsActivity", "checkUi_tabsPosition", tabsPosMethod);
        if (fadeViewMethod != null) ctx.addMethod("MainTabsActivity", "checkUi_fadeView", fadeViewMethod);

        resolveNewsFeedGates(ctx, scanner, mainTabsDesc);

        String vpaDesc = scanner.getSuperClass(mainTabsDesc);
        if (vpaDesc != null && !"Ljava/lang/Object;".equals(vpaDesc)) {
            String vpFieldName = null;
            String vpLayoutDesc = null;
            String vpFixedDesc = null;
            for (DexScanner.FieldInfo f : scanner.getFields(vpaDesc)) {
                if (f.isStatic) continue;
                String sup = scanner.getSuperClass(f.typeDesc);
                if (sup != null && !sup.startsWith("Landroid/") && !sup.startsWith("Ljava/")) {
                    vpFieldName = f.name;
                    vpLayoutDesc = f.typeDesc;
                    vpFixedDesc = sup;
                    break;
                }
            }
            if (vpFieldName != null && vpLayoutDesc != null) {
                ctx.addField("ViewPagerActivity", "viewPager", vpFieldName);
                ctx.addClass(ClassNames.VIEW_PAGER_ACTIVITY_PAGER_LAYOUT, vpLayoutDesc);

                String backwardMeth = null;
                String forwardMeth = null;
                for (DexScanner.MethodInfo m : scanner.getMethods(vpLayoutDesc)) {
                    if (!m.isStatic && "Z".equals(m.returnDesc)
                            && m.paramDescs.length == 1 && "Landroid/view/MotionEvent;".equals(m.paramDescs[0])) {
                        if ("canScrollBackward".equals(m.name)) {
                            backwardMeth = m.name;
                        } else if ("canScrollForward".equals(m.name)) {
                            forwardMeth = m.name;
                        } else if (m.containsConstInt(1)) {
                            forwardMeth = m.name;
                        } else {
                            backwardMeth = m.name;
                        }
                    }
                }
                if (backwardMeth != null) ctx.addMethod("ViewPagerActivityPagerLayout", "canScrollBackward", backwardMeth);
                if (forwardMeth != null) ctx.addMethod("ViewPagerActivityPagerLayout", "canScrollForward", forwardMeth);

                String getPosMeth = null;
                String scrollToPosMeth = null;
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(mainTabsDesc, "onBackPressed", new String[]{"Z"}, null)) {
                    if (!ref.ownerDesc.equals(vpFixedDesc) && !ref.ownerDesc.equals(vpLayoutDesc)) continue;
                    if (getPosMeth == null && ref.paramDescs.length == 0 && "I".equals(ref.returnDesc)) {
                        getPosMeth = ref.name;
                    } else if (scrollToPosMeth == null && ref.paramDescs.length == 1 && "I".equals(ref.paramDescs[0])
                            && ("Z".equals(ref.returnDesc) || "V".equals(ref.returnDesc))) {
                        scrollToPosMeth = ref.name;
                    }
                }
                if (getPosMeth == null && vpFixedDesc != null && MappingContext.hasZeroArgMethodNamed(scanner, vpFixedDesc, "getCurrentPosition")) {
                    getPosMeth = "getCurrentPosition";
                }
                if (scrollToPosMeth == null && vpFixedDesc != null) {
                    for (DexScanner.MethodInfo m : scanner.getMethods(vpFixedDesc)) {
                        if (!m.isStatic && "scrollToPosition".equals(m.name)
                                && m.paramDescs.length == 1 && "I".equals(m.paramDescs[0])) {
                            scrollToPosMeth = "scrollToPosition";
                            break;
                        }
                    }
                }
                if (getPosMeth != null) ctx.addMethod("ViewPagerFixed", "getCurrentPosition", getPosMeth);
                if (scrollToPosMeth != null) ctx.addMethod("ViewPagerFixed", "scrollToPosition", scrollToPosMeth);
            }
        }

        if (userConfigDesc != null) {
            String showCallsTabField = null;
            if (MappingContext.hasFieldNamed(scanner, userConfigDesc, "showCallsTab")) {
                showCallsTabField = "showCallsTab";
            }
            if (showCallsTabField == null) {
                for (DexScanner.MethodInfo m : scanner.getMethods(userConfigDesc)) {
                    if (m.codeOff == 0 || !m.usesString("showCallsTab")) continue;
                    DexScanner.FieldInfo fi = scanner.findInstanceFieldWrittenAfterString(
                            userConfigDesc, m.name, m.paramDescs, "showCallsTab", userConfigDesc, "Z", 12);
                    if (fi != null) {
                        showCallsTabField = fi.name;
                        break;
                    }
                }
            }
            if (showCallsTabField != null) {
                ctx.addField("UserConfig", "showCallsTab", showCallsTabField);
            }
        }
    }


    static void resolveRecyclerView(MappingContext ctx, DexScanner scanner) {
        String rvDesc = "Landroidx/recyclerview/widget/RecyclerView;";
        if (!MappingContext.hasClass(scanner, rvDesc)) {
            rvDesc = scanner.findClassByStrings(null, "Landroid/view/ViewGroup;",
                    "No adapter attached; skipping layout");
        }
        if (rvDesc == null) return;
        ctx.addClass("androidx.recyclerview.widget.RecyclerView", rvDesc);

        String scrollToPos = scanner.findMethodByString(rvDesc,
                "Cannot scroll to position a LayoutManager set. Call setLayoutManager with a non-null argument.",
                false, "V", "I");
        ctx.addMethod("RecyclerView", "scrollToPosition", scrollToPos);

        String smoothScrollToPos = scanner.findMethodByString(rvDesc,
                "Cannot smooth scroll without a LayoutManager set. Call setLayoutManager with a non-null argument.",
                false, "V", "I");
        ctx.addMethod("RecyclerView", "smoothScrollToPosition", smoothScrollToPos);

        // mLayout & LayoutManager descriptor
        String lmDesc = null;
        String mLayoutField = null;
        DexScanner.MethodInfo setLmMethod = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(rvDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 1) continue;
            String p0 = m.paramDescs[0];
            if (!p0.startsWith("L") || p0.startsWith("Ljava/") || p0.startsWith("Landroid/")) continue;
            if ("setLayoutManager".equals(m.name)
                    || m.usesString("LayoutManager ")
                    || m.usesString(" is already attached to a RecyclerView:")) {
                setLmMethod = m;
                lmDesc = p0;
                break;
            }
        }
        if (setLmMethod != null && lmDesc != null) {
            for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                    rvDesc, setLmMethod.name, setLmMethod.paramDescs, rvDesc)) {
                if (lmDesc.equals(wf.typeDesc)) {
                    mLayoutField = wf.name;
                    break;
                }
            }
        }
        ctx.addField("RecyclerView", "mLayout", mLayoutField);

        // LinearLayoutManager & scrollToPositionWithOffset
        String llmDesc = "Landroidx/recyclerview/widget/LinearLayoutManager;";
        if (!MappingContext.hasClass(scanner, llmDesc)) {
            llmDesc = lmDesc != null
                    ? scanner.findClassByStrings(null, lmDesc, "invalid orientation:")
                    : null;
        }
        if (llmDesc != null) {
            ctx.addClass("androidx.recyclerview.widget.LinearLayoutManager", llmDesc);
            String scrollWithOffset = null;
            DexScanner.MethodInfo smallestTwoInt = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(llmDesc)) {
                if (m.isStatic || m.name.startsWith("<") || m.name.startsWith("lambda$")) continue;
                if ("V".equals(m.returnDesc) && m.paramDescs.length == 2
                        && "I".equals(m.paramDescs[0]) && "I".equals(m.paramDescs[1])) {
                    if ("scrollToPositionWithOffset".equals(m.name)) {
                        scrollWithOffset = m.name;
                        break;
                    }
                    int sz = m.getInsnsSize();
                    if (sz > 0 && sz <= 25 && (smallestTwoInt == null || sz < smallestTwoInt.getInsnsSize())) {
                        smallestTwoInt = m;
                    }
                }
            }
            if (scrollWithOffset == null && smallestTwoInt != null) {
                scrollWithOffset = smallestTwoInt.name;
            }
            ctx.addMethod("LinearLayoutManager", "scrollToPositionWithOffset", scrollWithOffset);
        }

        // mAdapter & RecyclerView$Adapter#getItemCount
        String mAdapterField = null;
        String adapterDesc = null;
        String getItemCountMethod = null;
        for (DexScanner.FieldInfo f : scanner.getFields(rvDesc)) {
            if (!f.isStatic && "mAdapter".equals(f.name)) {
                mAdapterField = f.name;
                adapterDesc = f.typeDesc;
                break;
            }
        }
        if (adapterDesc != null) {
            for (DexScanner.MethodInfo m : scanner.getMethods(adapterDesc)) {
                if (!m.isStatic && "getItemCount".equals(m.name)
                        && "I".equals(m.returnDesc) && m.paramDescs.length == 0) {
                    getItemCountMethod = m.name;
                    break;
                }
            }
        }
        if (mAdapterField == null || getItemCountMethod == null) {
            for (DexScanner.FieldInfo f : scanner.getFields(rvDesc)) {
                if (f.isStatic) continue;
                String ft = f.typeDesc;
                if (ft == null || !ft.startsWith("L") || ft.startsWith("Ljava/") || ft.startsWith("Landroid/")) continue;
                if (ft.equals(lmDesc)) continue;
                if (!"Ljava/lang/Object;".equals(scanner.getSuperClass(ft))) continue;
                String abstractIntName = null;
                int abstractIntCount = 0;
                boolean hasCreateVh = false;
                for (DexScanner.MethodInfo m : scanner.getMethods(ft)) {
                    if (m.isStatic || m.codeOff != 0) continue;
                    if ("I".equals(m.returnDesc) && m.paramDescs.length == 0) {
                        abstractIntName = m.name;
                        abstractIntCount++;
                    } else if (m.paramDescs.length == 2
                            && "Landroid/view/ViewGroup;".equals(m.paramDescs[0])
                            && "I".equals(m.paramDescs[1])
                            && m.returnDesc != null && m.returnDesc.startsWith("L")) {
                        hasCreateVh = true;
                    }
                }
                if (hasCreateVh && abstractIntCount == 1 && abstractIntName != null) {
                    mAdapterField = f.name;
                    adapterDesc = ft;
                    getItemCountMethod = abstractIntName;
                    break;
                }
            }
        }
        if (adapterDesc == null) {
            for (DexScanner.FieldInfo f : scanner.getFields(rvDesc)) {
                if (f.isStatic) continue;
                String ft = f.typeDesc;
                if (ft == null || !ft.startsWith("L") || ft.startsWith("Ljava/") || ft.startsWith("Landroid/")) continue;
                if (ft.equals(lmDesc)) continue;
                if (!"Ljava/lang/Object;".equals(scanner.getSuperClass(ft))) continue;
                boolean hasObservableField = false;
                for (DexScanner.FieldInfo af : scanner.getFields(ft)) {
                    if (!af.isStatic && af.typeDesc != null
                            && scanner.isSubclassOf(af.typeDesc, "Landroid/database/Observable;")) {
                        hasObservableField = true;
                        break;
                    }
                }
                if (!hasObservableField) continue;
                boolean hasCreateVh = false;
                for (DexScanner.MethodInfo m : scanner.getMethods(ft)) {
                    if (m.isStatic) continue;
                    if (m.paramDescs.length == 2
                            && "Landroid/view/ViewGroup;".equals(m.paramDescs[0])
                            && "I".equals(m.paramDescs[1])
                            && m.returnDesc != null && m.returnDesc.startsWith("L")) {
                        hasCreateVh = true;
                        break;
                    }
                }
                if (hasCreateVh) {
                    if (mAdapterField == null) {
                        mAdapterField = f.name;
                    }
                    adapterDesc = ft;
                    break;
                }
            }
        }
        if (adapterDesc != null && getItemCountMethod == null) {
            Set<String> zeroArgInts = new HashSet<>();
            for (DexScanner.MethodInfo am : scanner.getMethods(adapterDesc)) {
                if (!am.isStatic && "I".equals(am.returnDesc) && am.paramDescs.length == 0) {
                    zeroArgInts.add(am.name);
                }
            }
            if (!zeroArgInts.isEmpty()) {
                Map<String, Integer> rvCalls = new HashMap<>();
                for (DexScanner.MethodInfo rm : scanner.getMethods(rvDesc)) {
                    if (rm.codeOff == 0) continue;
                    for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(rvDesc, rm.name, rm.paramDescs, adapterDesc)) {
                        if ("I".equals(mr.returnDesc) && mr.paramDescs.length == 0 && zeroArgInts.contains(mr.name)) {
                            rvCalls.put(mr.name, rvCalls.getOrDefault(mr.name, 0) + 1);
                        }
                    }
                }
                int bestItemCountCalls = 0;
                for (Map.Entry<String, Integer> e : rvCalls.entrySet()) {
                    if (e.getValue() > bestItemCountCalls) {
                        bestItemCountCalls = e.getValue();
                        getItemCountMethod = e.getKey();
                    }
                }
            }
        }
        ctx.addField("RecyclerView", "mAdapter", mAdapterField);
        ctx.addMethod("RecyclerView$Adapter", "getItemCount", getItemCountMethod);

        if (adapterDesc != null && !ctx.methodMap.containsKey("RecyclerView$Adapter#notifyDataSetChanged")) {
            String notifyMethod = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(adapterDesc)) {
                if (!m.isStatic && "notifyDataSetChanged".equals(m.name)
                        && "V".equals(m.returnDesc) && m.paramDescs.length == 0) {
                    notifyMethod = m.name;
                    break;
                }
            }
            if (notifyMethod == null) {
                String observableField = null;
                for (DexScanner.FieldInfo f : scanner.getFields(adapterDesc)) {
                    if (!f.isStatic && f.typeDesc != null
                            && scanner.isSubclassOf(f.typeDesc, "Landroid/database/Observable;")) {
                        observableField = f.name;
                        break;
                    }
                }
                String uniqueObs = null;
                boolean multiObs = false;
                for (DexScanner.MethodInfo m : scanner.getMethods(adapterDesc)) {
                    if (m.isStatic || m.codeOff == 0
                            || m.name.startsWith("<") || m.name.startsWith("lambda$")) {
                        continue;
                    }
                    if (!"V".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
                    int sz = m.getInsnsSize();
                    if (sz <= 0 || sz > 10) continue;
                    if (observableField != null && m.readsFieldNamed(observableField)) {
                        if (uniqueObs == null) uniqueObs = m.name;
                        else if (!uniqueObs.equals(m.name)) multiObs = true;
                    }
                }
                if (!multiObs && uniqueObs != null) {
                    notifyMethod = uniqueObs;
                }
            }
            ctx.addMethod("RecyclerView$Adapter", "notifyDataSetChanged", notifyMethod);
        }
    }

    static void resolveHidePhoneTargets(MappingContext ctx, DexScanner scanner) {
        String userDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_USER);
        resolveSettingsActivityHidePhone(ctx, scanner, userDesc);
        resolveSpoilersTextViewAndCell(ctx, scanner);
        resolveTextStyleSpan(ctx, scanner);
    }

    private static void resolveSettingsActivityHidePhone(
            MappingContext ctx, DexScanner scanner, String userDesc) {
        String settingsDesc = null;
        if (ctx.classMap.containsKey(ClassNames.SETTINGS_ACTIVITY)) {
            settingsDesc = DexScanner.javaToDesc(ctx.classMap.get(ClassNames.SETTINGS_ACTIVITY));
        } else if (MappingContext.hasClass(scanner, "Lorg/telegram/ui/SettingsActivity;")) {
            settingsDesc = "Lorg/telegram/ui/SettingsActivity;";
            ctx.addClass(ClassNames.SETTINGS_ACTIVITY, settingsDesc);
        }
        if (settingsDesc == null || userDesc == null) return;

        DexScanner.MethodInfo setInfoMeth = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(settingsDesc)) {
            if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1
                    && userDesc.equals(m.paramDescs[0])) {
                if ("setInfo".equals(m.name)) {
                    setInfoMeth = m;
                    break;
                }
                if (setInfoMeth == null || m.getInsnsSize() > setInfoMeth.getInsnsSize()) {
                    setInfoMeth = m;
                }
            }
        }
        if (setInfoMeth == null) return;

        ctx.addMethod("SettingsActivity", "setInfo", setInfoMeth.name);
        for (DexScanner.MethodInfo m : scanner.getMethods(settingsDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
            if ("<init>".equals(m.name) || "<clinit>".equals(m.name)
                    || "onResume".equals(m.name) || "onPause".equals(m.name)
                    || "onFragmentDestroy".equals(m.name) || m.getInsnsSize() > 24) {
                continue;
            }
            boolean callsSetInfo = false;
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    settingsDesc, m.name, m.paramDescs, settingsDesc)) {
                if (setInfoMeth.name.equals(ref.name) && ref.paramDescs.length == 1
                        && userDesc.equals(ref.paramDescs[0])) {
                    callsSetInfo = true;
                    break;
                }
            }
            if (callsSetInfo) {
                if ("setInfo".equals(m.name)) {
                    ctx.addMethod("SettingsActivity", "setInfo0", m.name);
                    break;
                }
                if (!ctx.methodMap.containsKey("SettingsActivity#setInfo0")) {
                    ctx.addMethod("SettingsActivity", "setInfo0", m.name);
                }
            }
        }

        String subtitleField = null;
        for (DexScanner.FieldInfo f : scanner.getFields(settingsDesc)) {
            if (!f.isStatic && isTextViewOrSubclass(scanner, f.typeDesc)
                    && "subtitleView".equals(f.name)) {
                subtitleField = f.name;
                break;
            }
        }
        if (subtitleField == null) {
            List<String> tvReads = new ArrayList<>();
            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                    settingsDesc, setInfoMeth.name, setInfoMeth.paramDescs, settingsDesc)) {
                if (isTextViewOrSubclass(scanner, rf.typeDesc) && !tvReads.contains(rf.name)) {
                    tvReads.add(rf.name);
                }
            }
            if (tvReads.size() >= 2) {
                subtitleField = tvReads.get(1);
            }
        }
        if (subtitleField != null) {
            ctx.addField("SettingsActivity", "subtitleView", subtitleField);
        }
    }

    private static boolean isTextViewOrSubclass(DexScanner scanner, String typeDesc) {
        return "Landroid/widget/TextView;".equals(typeDesc)
                || (typeDesc != null && scanner.isSubclassOf(typeDesc, "Landroid/widget/TextView;"));
    }

    private static void resolveSpoilersTextViewAndCell(MappingContext ctx, DexScanner scanner) {
        String spoilersDesc = MappingContext.hasClass(scanner, "Lorg/telegram/ui/Components/spoilers/SpoilersTextView;")
                ? "Lorg/telegram/ui/Components/spoilers/SpoilersTextView;" : null;
        String tdcDesc = ctx.classMap.containsKey(ClassNames.TEXT_DETAIL_CELL)
                ? DexScanner.javaToDesc(ctx.classMap.get(ClassNames.TEXT_DETAIL_CELL))
                : null;
        if (spoilersDesc == null && tdcDesc != null) {
            for (DexScanner.FieldInfo f : scanner.getFields(tdcDesc)) {
                if (f.isStatic || !isSpoilersTextViewClass(scanner, f.typeDesc)) {
                    continue;
                }
                if (hasContextOneArgConstructor(scanner, f.typeDesc)) {
                    spoilersDesc = f.typeDesc;
                    break;
                }
            }
        }
        if (spoilersDesc != null) {
            ctx.addClass(ClassNames.SPOILERS_TEXT_VIEW, spoilersDesc);
        }

        if (tdcDesc != null) {
            String textViewField = null;
            if (spoilersDesc != null) {
                String firstMatch = null;
                for (DexScanner.FieldInfo f : scanner.getFields(tdcDesc)) {
                    if (!f.isStatic && spoilersDesc.equals(f.typeDesc)) {
                        if ("textView".equals(f.name)) {
                            textViewField = f.name;
                            break;
                        }
                        if (firstMatch == null) {
                            firstMatch = f.name;
                        }
                    }
                }
                if (textViewField == null) {
                    textViewField = firstMatch;
                }
            }
            if (textViewField != null) {
                ctx.addField("TextDetailCell", "textView", textViewField);
            }
        }
    }

    private static void resolveTextStyleSpan(MappingContext ctx, DexScanner scanner) {
        String tssDesc = MappingContext.hasClass(scanner, "Lorg/telegram/ui/Components/TextStyleSpan;")
                ? "Lorg/telegram/ui/Components/TextStyleSpan;" : null;
        String runDesc = MappingContext.hasClass(scanner, "Lorg/telegram/ui/Components/TextStyleSpan$TextStyleRun;")
                ? "Lorg/telegram/ui/Components/TextStyleSpan$TextStyleRun;" : null;
        String msgEntityDesc = ctx.resolvedDescOrRaw("org.telegram.tgnet.TLRPC$MessageEntity");
        if (tssDesc == null || runDesc == null) {
            final String[] found = new String[2];
            scanner.findClassByPredicate(null, "Landroid/text/style/MetricAffectingSpan;", (desc, fields, methods) -> {
                for (DexScanner.MethodInfo m : methods) {
                    if (!"<init>".equals(m.name) || m.paramDescs.length < 1 || m.paramDescs.length > 3) continue;
                    String candRun = m.paramDescs[0];
                    if (candRun == null || !candRun.startsWith("L")
                            || candRun.startsWith("Ljava/") || candRun.startsWith("Landroid/")) {
                        continue;
                    }
                    boolean restInts = true;
                    for (int pi = 1; pi < m.paramDescs.length; pi++) {
                        if (!"I".equals(m.paramDescs[pi])) {
                            restInts = false;
                            break;
                        }
                    }
                    if (!restInts) continue;

                    int intCount = 0;
                    boolean hasMsgEntityField = false;
                    for (DexScanner.FieldInfo rf : scanner.getFields(candRun)) {
                        if (rf.isStatic) continue;
                        if ("I".equals(rf.typeDesc)) {
                            intCount++;
                        } else if (msgEntityDesc.equals(rf.typeDesc)) {
                            hasMsgEntityField = true;
                        }
                    }
                    if (intCount < 3) continue;
                    boolean hasFontString = false;
                    if (!hasMsgEntityField) {
                        for (DexScanner.MethodInfo rm : scanner.getMethods(candRun)) {
                            if (rm.usesString("fonts/mw_bold.ttf")
                                    || rm.usesString("fonts/ritalic.ttf")
                                    || rm.usesString("fonts/rmediumitalic.ttf")) {
                                hasFontString = true;
                                break;
                            }
                        }
                    }
                    if (hasMsgEntityField || hasFontString) {
                        found[0] = desc;
                        found[1] = candRun;
                        return true;
                    }
                }
                return false;
            });
            if (tssDesc == null) tssDesc = found[0];
            if (runDesc == null) runDesc = found[1];
        }
        if (tssDesc != null && runDesc != null) {
            ctx.addClass(ClassNames.TEXT_STYLE_SPAN, tssDesc);
            ctx.addClass(ClassNames.TEXT_STYLE_RUN, runDesc);
            String flagsField = null;
            for (DexScanner.FieldInfo f : scanner.getFields(runDesc)) {
                if (!f.isStatic && "I".equals(f.typeDesc) && "flags".equals(f.name)) {
                    flagsField = f.name;
                    break;
                }
            }
            if (flagsField == null) {
                for (DexScanner.MethodInfo m : scanner.getMethods(runDesc)) {
                    if ("<init>".equals(m.name) && m.paramDescs.length == 1
                            && runDesc.equals(m.paramDescs[0])) {
                        for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                                runDesc, "<init>", m.paramDescs, runDesc)) {
                            if ("I".equals(wf.typeDesc)) {
                                flagsField = wf.name;
                                break;
                            }
                        }
                        break;
                    }
                }
            }
            if (flagsField != null) {
                ctx.addField("TextStyleRun", "flags", flagsField);
            }
        }
    }

    private static boolean hasContextOneArgConstructor(DexScanner scanner, String desc) {
        for (DexScanner.MethodInfo m : scanner.getMethods(desc)) {
            if ("<init>".equals(m.name) && m.paramDescs.length == 1
                    && "Landroid/content/Context;".equals(m.paramDescs[0])) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSpoilersTextViewClass(DexScanner scanner, String desc) {
        if (desc == null || "Landroid/widget/TextView;".equals(desc)
                || !scanner.isSubclassOf(desc, "Landroid/widget/TextView;")) {
            return false;
        }
        boolean hasStack = false;
        boolean hasPath = false;
        for (DexScanner.FieldInfo f : scanner.getFields(desc)) {
            if (f.isStatic) continue;
            if ("Ljava/util/Stack;".equals(f.typeDesc)) hasStack = true;
            else if ("Landroid/graphics/Path;".equals(f.typeDesc)) hasPath = true;
            if (hasStack && hasPath) return true;
        }
        return false;
    }

    private static void resolveNewsFeedGates(MappingContext ctx, DexScanner scanner, String mainTabsDesc) {
        String msgCtrlDesc = ctx.resolvedDescOrRaw(ClassNames.MESSAGES_CONTROLLER);
        if (msgCtrlDesc == null || mainTabsDesc == null) return;

        Set<String> calledBoolMethods = new LinkedHashSet<>();
        for (DexScanner.MethodInfo m : scanner.getMethods(mainTabsDesc)) {
            if (!"onFragmentCreate".equals(m.name) || m.paramDescs.length != 0) continue;
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    mainTabsDesc, m.name, m.paramDescs, msgCtrlDesc)) {
                if ("Z".equals(ref.returnDesc) && ref.paramDescs.length == 0) {
                    calledBoolMethods.add(ref.name);
                }
            }
        }
        if (calledBoolMethods.isEmpty()) {
            for (DexScanner.MethodInfo m : scanner.getMethods(mainTabsDesc)) {
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                        mainTabsDesc, m.name, m.paramDescs, msgCtrlDesc)) {
                    if ("Z".equals(ref.returnDesc) && ref.paramDescs.length == 0) {
                        calledBoolMethods.add(ref.name);
                    }
                }
            }
        }
        if (calledBoolMethods.isEmpty()) return;

        String availMethod = null;
        Set<String> stringMatchedAvail = new LinkedHashSet<>();
        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 0
                    && m.usesString("enabled") && m.usesString("disabled") && m.usesString("premium")) {
                stringMatchedAvail.add(m.name);
                if (availMethod == null && calledBoolMethods.contains(m.name)) {
                    availMethod = m.name;
                }
            }
        }
        String userConfigDesc = ctx.resolvedDescOrRaw(ClassNames.USER_CONFIG);
        // Fallback for forks (e.g. Forkgram 13.4.5+) that wrap isNewsFeedAvailable() with a custom toggle before calling the original method
        if (availMethod == null && !stringMatchedAvail.isEmpty()) {
            Set<String> wrapperCandidates = new LinkedHashSet<>();
            for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
                if (m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 0
                        || !calledBoolMethods.contains(m.name)
                        || "callsTabShown".equals(m.name)) {
                    continue;
                }
                boolean delegatesToAvail = false;
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                        msgCtrlDesc, m.name, m.paramDescs, msgCtrlDesc)) {
                    if ("Z".equals(ref.returnDesc) && ref.paramDescs.length == 0
                            && stringMatchedAvail.contains(ref.name)) {
                        delegatesToAvail = true;
                        break;
                    }
                }
                if (!delegatesToAvail) continue;
                if (readsUserConfigBoolField(scanner, msgCtrlDesc, m, userConfigDesc)) {
                    continue;
                }
                wrapperCandidates.add(m.name);
            }
            if (wrapperCandidates.size() == 1) {
                availMethod = wrapperCandidates.iterator().next();
            }
        }
        if (availMethod == null) return;
        ctx.addMethod("MessagesController", "isNewsFeedAvailable", availMethod);

        String callsTabShownMethod = resolveCallsTabShownMethod(
                ctx, scanner, msgCtrlDesc, calledBoolMethods, availMethod, stringMatchedAvail);
        if (callsTabShownMethod != null) {
            ctx.addMethod("MessagesController", "callsTabShown", callsTabShownMethod);
        }

        String checkOptionalTabsMethod = resolveMainTabsCheckOptionalTabsMethod(
                ctx, scanner, mainTabsDesc, msgCtrlDesc, availMethod, callsTabShownMethod);
        if (checkOptionalTabsMethod != null) {
            ctx.addMethod("MainTabsActivity", "checkOptionalTabs", checkOptionalTabsMethod);
        }
    }

    private static boolean isViewSubclass(DexScanner scanner, String classDesc) {
        if (classDesc == null || !classDesc.startsWith("L")
                || classDesc.startsWith("Ljava/")
                || classDesc.startsWith("Landroid/")
                || classDesc.startsWith("Landroidx/")) {
            return false;
        }
        return scanner.isSubclassOf(classDesc, "Landroid/widget/LinearLayout;")
                || scanner.isSubclassOf(classDesc, "Landroid/widget/FrameLayout;")
                || scanner.isSubclassOf(classDesc, "Landroid/view/ViewGroup;")
                || scanner.isSubclassOf(classDesc, "Landroid/view/View;");
    }

    private static boolean readsUserConfigBoolField(
            DexScanner scanner, String ownerDesc, DexScanner.MethodInfo m, String userConfigDesc) {
        if (userConfigDesc == null) return false;
        for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                ownerDesc, m.name, m.paramDescs, userConfigDesc)) {
            if ("Z".equals(rf.typeDesc)) {
                return true;
            }
        }
        return false;
    }

    private static String resolveCallsTabShownMethod(
            MappingContext ctx,
            DexScanner scanner,
            String msgCtrlDesc,
            Set<String> calledBoolMethods,
            String availMethod,
            Set<String> stringMatchedAvail) {
        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if (!m.isStatic && "callsTabShown".equals(m.name)
                    && m.paramDescs.length == 0 && "Z".equals(m.returnDesc)) {
                return m.name;
            }
        }
        String userConfigDesc = ctx.resolvedDescOrRaw(ClassNames.USER_CONFIG);
        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if (m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 0
                    || availMethod.equals(m.name)
                    || (stringMatchedAvail != null && stringMatchedAvail.contains(m.name))
                    || !calledBoolMethods.contains(m.name)) {
                continue;
            }
            boolean callsAvail = false;
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    msgCtrlDesc, m.name, m.paramDescs, msgCtrlDesc)) {
                if ((availMethod.equals(ref.name)
                        || (stringMatchedAvail != null && stringMatchedAvail.contains(ref.name)))
                        && ref.paramDescs.length == 0
                        && "Z".equals(ref.returnDesc)) {
                    callsAvail = true;
                    break;
                }
            }
            if (!callsAvail) continue;
            if (userConfigDesc != null && !readsUserConfigBoolField(scanner, msgCtrlDesc, m, userConfigDesc)) {
                continue;
            }
            return m.name;
        }
        return null;
    }

    private static String resolveMainTabsCheckOptionalTabsMethod(
            MappingContext ctx,
            DexScanner scanner,
            String mainTabsDesc,
            String msgCtrlDesc,
            String availMethod,
            String callsTabShownMethod) {
        for (DexScanner.MethodInfo m : scanner.getMethods(mainTabsDesc)) {
            if (!m.isStatic && "checkOptionalTabs".equals(m.name)
                    && m.paramDescs.length == 0 && "V".equals(m.returnDesc)) {
                return m.name;
            }
        }
        String mappedOnResume = ctx.methodMap.get("MainTabsActivity#onResume");
        String mappedTabsPos = ctx.methodMap.get("MainTabsActivity#checkUi_tabsPosition");
        String mappedFadeView = ctx.methodMap.get("MainTabsActivity#checkUi_fadeView");
        String showFeedField = ctx.fieldMap.get("MainTabsActivity#showFeedTab");

        for (DexScanner.MethodInfo m : scanner.getMethods(mainTabsDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
            if ("<init>".equals(m.name) || "<clinit>".equals(m.name)
                    || "onFragmentCreate".equals(m.name) || "onResume".equals(m.name)
                    || (mappedOnResume != null && mappedOnResume.equals(m.name))
                    || (mappedTabsPos != null && mappedTabsPos.equals(m.name))
                    || (mappedFadeView != null && mappedFadeView.equals(m.name))) {
                continue;
            }
            boolean callsAvail = false;
            boolean callsCallsShown = (callsTabShownMethod == null);
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    mainTabsDesc, m.name, m.paramDescs, msgCtrlDesc)) {
                if ("Z".equals(ref.returnDesc) && ref.paramDescs.length == 0) {
                    if (availMethod.equals(ref.name)) callsAvail = true;
                    if (callsTabShownMethod != null && callsTabShownMethod.equals(ref.name)) {
                        callsCallsShown = true;
                    }
                }
            }
            if (!callsAvail || !callsCallsShown) continue;

            boolean writesBoolField = false;
            for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                    mainTabsDesc, m.name, m.paramDescs, mainTabsDesc)) {
                if (!wf.isStatic && "Z".equals(wf.typeDesc)
                        && (showFeedField == null || showFeedField.equals(wf.name))) {
                    writesBoolField = true;
                    break;
                }
            }
            if (writesBoolField) {
                return m.name;
            }
        }
        return null;
    }

    private static String resolveMainTabsIndexToPosition(
            DexScanner scanner, String mainTabsDesc, String selectTabMethod) {
        if (selectTabMethod != null) {
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    mainTabsDesc, selectTabMethod, new String[]{"I", "Z"}, mainTabsDesc)) {
                if (ref.paramDescs.length == 1 && "I".equals(ref.paramDescs[0]) && "I".equals(ref.returnDesc)) {
                    return ref.name;
                }
            }
        }
        String single = null;
        int count = 0;
        for (DexScanner.MethodInfo m : scanner.getMethods(mainTabsDesc)) {
            if (m.paramDescs.length == 1 && "I".equals(m.paramDescs[0]) && "I".equals(m.returnDesc)) {
                if ("indexToPosition".equals(m.name)) {
                    return m.name;
                }
                single = m.name;
                count++;
            }
        }
        return count == 1 ? single : null;
    }

    private static void resolveProxyListActivity(
            MappingContext ctx, DexScanner scanner, String proxyListDesc) {
        String updateRowsName = null;
        int updateRowsParamCount = Integer.MAX_VALUE;
        java.util.LinkedHashSet<String> rowFields = new java.util.LinkedHashSet<>();

        for (DexScanner.MethodInfo m : scanner.getMethods(proxyListDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc)) {
                continue;
            }
            boolean isOneBool = m.paramDescs.length == 1 && "Z".equals(m.paramDescs[0]);
            boolean isTwoBool = m.paramDescs.length == 2
                    && "Z".equals(m.paramDescs[0]) && "Z".equals(m.paramDescs[1]);
            if (!isOneBool && !isTwoBool) {
                continue;
            }
            java.util.LinkedHashSet<String> intFields = new java.util.LinkedHashSet<>();
            for (DexScanner.FieldInfo f : scanner.getWrittenFieldsInMethod(
                    proxyListDesc, m.name, m.paramDescs, proxyListDesc)) {
                if ("I".equals(f.typeDesc)) {
                    intFields.add(f.name);
                }
            }
            if ("updateRows".equals(m.name) || intFields.size() >= 4) {
                boolean prefer = updateRowsName == null
                        || "updateRows".equals(m.name)
                        || (m.paramDescs.length < updateRowsParamCount && !"updateRows".equals(updateRowsName))
                        || (m.paramDescs.length == updateRowsParamCount && intFields.size() > rowFields.size());
                if (prefer) {
                    updateRowsName = m.name;
                    updateRowsParamCount = m.paramDescs.length;
                    rowFields = intFields;
                }
                if ("updateRows".equals(m.name) && isOneBool) break;
            }
        }

        if (updateRowsName != null) {
            ctx.addMethod("ProxyListActivity", "updateRows", updateRowsName);
        }
        if (!rowFields.isEmpty()) {
            ctx.addField("ProxyListActivity", "rowFields", String.join(",", rowFields));
        }
        if (MappingContext.hasFieldNamed(scanner, proxyListDesc, "useProxyRow")) {
            ctx.addField("ProxyListActivity", "useProxyRow", "useProxyRow");
        }
        if (MappingContext.hasFieldNamed(scanner, proxyListDesc, "proxyAddRow")) {
            ctx.addField("ProxyListActivity", "proxyAddRow", "proxyAddRow");
        }

        String listViewField = null;
        boolean listViewIsRecycler = false;
        String listAdapterField = null;
        for (DexScanner.FieldInfo f : scanner.getFields(proxyListDesc)) {
            if (f.isStatic || !f.typeDesc.startsWith("L")) continue;
            boolean isRecycler = scanner.isSubclassOf(f.typeDesc, "Landroidx/recyclerview/widget/RecyclerView;");
            boolean isNamedViewGroup = "listView".equals(f.name)
                    && (isRecycler || scanner.isSubclassOf(f.typeDesc, "Landroid/view/ViewGroup;"));
            if (isRecycler) {
                if (!listViewIsRecycler || "listView".equals(f.name)) {
                    listViewField = f.name;
                    listViewIsRecycler = true;
                }
            } else if (isNamedViewGroup) {
                if (listViewField == null) {
                    listViewField = f.name;
                }
            } else if (listAdapterField == null && !"Ljava/util/ArrayList;".equals(f.typeDesc)) {
                for (DexScanner.MethodInfo ctor : scanner.getMethods(f.typeDesc)) {
                    if ("<init>".equals(ctor.name)
                            && ctor.paramDescs.length == 2
                            && proxyListDesc.equals(ctor.paramDescs[0])
                            && "Landroid/content/Context;".equals(ctor.paramDescs[1])) {
                        listAdapterField = f.name;
                        break;
                    }
                }
            }
        }
        if (listViewField != null) {
            ctx.addField("ProxyListActivity", "listView", listViewField);
        }
        if (listAdapterField != null) {
            ctx.addField("ProxyListActivity", "listAdapter", listAdapterField);
        }
    }

    static void resolveSpoilerTargets(MappingContext ctx, DexScanner scanner) {
        // 1. SpoilerEffect + master 8-arg addSpoilers(View, Layout, int, int, Spanned, Stack, List|ArrayList, ArrayList)
        String seDesc = null;
        String addSpoilersMethod = null;
        String stvName = ctx.classMap.get(ClassNames.SPOILERS_TEXT_VIEW);
        if (stvName != null) {
            String stvDesc = DexScanner.javaToDesc(stvName);
            outerSe:
            for (DexScanner.MethodInfo m : scanner.getMethods(stvDesc)) {
                for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(stvDesc, m.name, m.paramDescs, null)) {
                    if (mr.paramDescs.length == 8 && "Ljava/util/Stack;".equals(mr.paramDescs[5])) {
                        for (DexScanner.MethodInfo sm : scanner.getMethods(mr.ownerDesc)) {
                            if (isMasterAddSpoilersSignature(sm)) {
                                seDesc = mr.ownerDesc;
                                addSpoilersMethod = sm.name;
                                break outerSe;
                            }
                        }
                    }
                }
            }
        }
        if (seDesc == null) {
            final String[] found = new String[2];
            scanner.findClassByPredicate(null, (desc, fs, ms) -> {
                for (DexScanner.MethodInfo m : ms) {
                    if (isMasterAddSpoilersSignature(m)) {
                        found[0] = desc;
                        found[1] = m.name;
                        return true;
                    }
                }
                return false;
            });
            seDesc = found[0];
            addSpoilersMethod = found[1];
        }
        if (seDesc != null) {
            ctx.addClass(ClassNames.SPOILER_EFFECT, seDesc);
            if (addSpoilersMethod != null) {
                ctx.addMethod("SpoilerEffect", "addSpoilers", addSpoilersMethod);
            }
        }

        // 2. MessageObject: hasMediaSpoilers(), needDrawBluredPreview(), isHiddenSensitive(), TLRPC$MessageMedia.spoiler
        String moDesc = ctx.resolvedDescOrRaw(ClassNames.MESSAGE_OBJECT);
        String mediaDesc = ctx.resolvedDescOrRaw("org.telegram.tgnet.TLRPC$MessageMedia");
        String mcDesc = ctx.resolvedDescOrRaw(ClassNames.MESSAGES_CONTROLLER);
        String hmsMethod = null;
        if (moDesc != null && mediaDesc != null && mcDesc != null) {
            List<DexScanner.MethodInfo> moMethods = scanner.getMethods(moDesc);
            Map<String, DexScanner.MethodInfo> zeroBoolMethods = new HashMap<>();
            for (DexScanner.MethodInfo m : moMethods) {
                if (!m.isStatic && m.paramDescs.length == 0 && "Z".equals(m.returnDesc)) {
                    zeroBoolMethods.put(m.name, m);
                }
            }
            for (DexScanner.MethodInfo m : zeroBoolMethods.values()) {
                int sz = m.getInsnsSize();
                if (sz < 20 || sz > 120) continue;
                List<DexScanner.FieldInfo> rf = scanner.getReadInstanceFieldsInMethod(moDesc, m.name, m.paramDescs, mediaDesc);
                String zField = null;
                for (DexScanner.FieldInfo f : rf) {
                    if ("Z".equals(f.typeDesc)) {
                        if ("spoiler".equals(f.name)) {
                            zField = f.name;
                            break;
                        }
                        if (zField == null) zField = f.name;
                    }
                }
                if (zField == null) continue;
                String blurMethod = null;
                String sensMethod = null;
                for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(moDesc, m.name, m.paramDescs, moDesc)) {
                    if (mr.paramDescs.length != 0 || !"Z".equals(mr.returnDesc)) continue;
                    DexScanner.MethodInfo callee = zeroBoolMethods.get(mr.name);
                    if (callee == null) continue;
                    if (blurMethod == null && callsMathMaxRecursive(scanner, moDesc, moMethods, callee, 1)) {
                        blurMethod = callee.name;
                    }
                    if (sensMethod == null && callee.getInsnsSize() <= 45
                            && !scanner.getCalledMethodsInMethod(moDesc, callee.name, callee.paramDescs, mcDesc).isEmpty()) {
                        sensMethod = callee.name;
                    }
                }
                if (blurMethod != null && sensMethod != null) {
                    hmsMethod = m.name;
                    ctx.addMethod("MessageObject", "hasMediaSpoilers", hmsMethod);
                    ctx.addMethod("MessageObject", "needDrawBluredPreview", blurMethod);
                    ctx.addMethod("MessageObject", "isHiddenSensitive", sensMethod);
                    ctx.addField("TLRPC$MessageMedia", "spoiler", zField);

                    // tgnet-obfuscated fallback (e.g. Nekogram): resolve TLRPC$MessageMedia#ttl_seconds
                    // from needDrawBluredPreview() and MessageObject#isSecretMedia() from ttl + ttl_seconds.
                    String ttlSec = ctx.fieldMap.get("TLRPC$MessageMedia#ttl_seconds");
                    if (ttlSec == null) {
                        Set<String> blurMediaInts = new HashSet<>();
                        for (DexScanner.FieldInfo fi : scanner.getReadInstanceFieldsInMethod(
                                moDesc, blurMethod, new String[0], mediaDesc)) {
                            if ("I".equals(fi.typeDesc)) {
                                blurMediaInts.add(fi.name);
                            }
                        }
                        if (blurMediaInts.size() == 1) {
                            ttlSec = blurMediaInts.iterator().next();
                            ctx.addField("TLRPC$MessageMedia", "ttl_seconds", ttlSec);
                        }
                    }
                    if (ttlSec != null && !ctx.methodMap.containsKey("MessageObject#isSecretMedia")) {
                        String msgDesc = ctx.resolvedDescOrRaw(ClassNames.MESSAGE);
                        String msgTtl = ctx.fieldMap.get("TLRPC$Message#ttl");
                        DexScanner.MethodInfo bestSecMedia = null;
                        for (DexScanner.MethodInfo cand : zeroBoolMethods.values()) {
                            if (blurMethod.equals(cand.name)) continue;
                            boolean readsTtlSec = false;
                            for (DexScanner.FieldInfo fi : scanner.getReadInstanceFieldsInMethod(
                                    moDesc, cand.name, cand.paramDescs, mediaDesc)) {
                                if (ttlSec.equals(fi.name) && "I".equals(fi.typeDesc)) {
                                    readsTtlSec = true;
                                    break;
                                }
                            }
                            if (!readsTtlSec) continue;
                            boolean readsMsgTtl = false;
                            if (msgDesc != null && msgTtl != null) {
                                for (DexScanner.FieldInfo fi : scanner.getReadInstanceFieldsInMethod(
                                        moDesc, cand.name, cand.paramDescs, msgDesc)) {
                                    if (msgTtl.equals(fi.name) && "I".equals(fi.typeDesc)) {
                                        readsMsgTtl = true;
                                        break;
                                    }
                                }
                            }
                            if (readsMsgTtl && (bestSecMedia == null || cand.getInsnsSize() < bestSecMedia.getInsnsSize())) {
                                bestSecMedia = cand;
                            }
                        }
                        if (bestSecMedia != null) {
                            ctx.addMethod("MessageObject", "isSecretMedia", bestSecMedia.name);
                        }
                    }
                    break;
                }
            }
        }

        // 3. SendMessagesHelper.retrySendMessage & ChatActivityEnterView.doneEditingMessage (bypass guards)
        if (hmsMethod != null && moDesc != null) {
            String smhDesc = ctx.resolvedDescOrRaw(ClassNames.SEND_MESSAGES_HELPER);
            if (smhDesc != null) {
                outerRetry:
                for (DexScanner.MethodInfo m : scanner.getMethods(smhDesc)) {
                    if (!isRetrySendMessageSignature(m, moDesc)) {
                        continue;
                    }
                    for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(smhDesc, m.name, m.paramDescs, moDesc)) {
                        if (hmsMethod.equals(mr.name) && mr.paramDescs.length == 0 && "Z".equals(mr.returnDesc)) {
                            ctx.addMethod("SendMessagesHelper", "retrySendMessage", m.name);
                            break outerRetry;
                        }
                    }
                }
            }

            List<String> enterViewCandidates = new ArrayList<>();
            if (MappingContext.hasClass(scanner, "Lorg/telegram/ui/Components/ChatActivityEnterView;")) {
                enterViewCandidates.add("Lorg/telegram/ui/Components/ChatActivityEnterView;");
            }
            String caDesc = ctx.resolvedDescOrRaw(ClassNames.CHAT_ACTIVITY);
            String evField = ctx.fieldMap.get("ChatActivity#chatActivityEnterView");
            if (caDesc != null && evField != null) {
                for (DexScanner.FieldInfo f : scanner.getFields(caDesc)) {
                    if (evField.equals(f.name)) {
                        String cur = f.typeDesc;
                        for (int hop = 0; hop < 3 && cur != null && !cur.startsWith("Landroid/"); hop++) {
                            if (!enterViewCandidates.contains(cur)) enterViewCandidates.add(cur);
                            cur = scanner.getSuperClass(cur);
                        }
                        break;
                    }
                }
            }
            outerEv:
            for (String cand : enterViewCandidates) {
                for (DexScanner.MethodInfo m : scanner.getMethods(cand)) {
                    if (!m.isStatic && "V".equals(m.returnDesc)
                            && (m.paramDescs.length == 0 || (m.paramDescs.length == 1 && "Z".equals(m.paramDescs[0])))
                            && m.getInsnsSize() >= 200) {
                        for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(cand, m.name, m.paramDescs, moDesc)) {
                            if (hmsMethod.equals(mr.name) && mr.paramDescs.length == 0 && "Z".equals(mr.returnDesc)) {
                                ctx.addClass(ClassNames.CHAT_ACTIVITY_ENTER_VIEW, cand);
                                ctx.addMethod("ChatActivityEnterView", "doneEditingMessage", m.name);
                                break outerEv;
                            }
                        }
                    }
                }
            }
        }

        // 4. NotificationsController.replaceSpoilers(MessageObject) -> String
        String ncDesc = ctx.resolvedDescOrRaw(ClassNames.NOTIFICATIONS_CONTROLLER);
        if (ncDesc != null && moDesc != null) {
            List<DexScanner.MethodInfo> ncMethods = scanner.getMethods(ncDesc);
            for (DexScanner.MethodInfo m : ncMethods) {
                if (m.paramDescs.length == 1 && moDesc.equals(m.paramDescs[0])
                        && "Ljava/lang/String;".equals(m.returnDesc)) {
                    int sz = m.getInsnsSize();
                    if (sz >= 10 && sz <= 200 && usesStringBuilderReplaceRecursive(scanner, ncDesc, ncMethods, m, 1)) {
                        ctx.addMethod("NotificationsController", "replaceSpoilers", m.name);
                        break;
                    }
                }
            }
        }
    }

    private static boolean isRetrySendMessageSignature(DexScanner.MethodInfo m, String moDesc) {
        if (m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 3) return false;
        boolean hasLong = false;
        boolean hasBool = false;
        boolean hasMsgObj = false;
        for (String p : m.paramDescs) {
            if ("J".equals(p)) hasLong = true;
            else if ("Z".equals(p)) hasBool = true;
            else if (moDesc.equals(p)) hasMsgObj = true;
        }
        return hasLong && hasBool && hasMsgObj;
    }

    private static boolean isMasterAddSpoilersSignature(DexScanner.MethodInfo m) {
        if (!m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 8) return false;
        return "Landroid/view/View;".equals(m.paramDescs[0])
                && "Landroid/text/Layout;".equals(m.paramDescs[1])
                && "I".equals(m.paramDescs[2])
                && "I".equals(m.paramDescs[3])
                && "Landroid/text/Spanned;".equals(m.paramDescs[4])
                && "Ljava/util/Stack;".equals(m.paramDescs[5])
                && ("Ljava/util/List;".equals(m.paramDescs[6]) || "Ljava/util/ArrayList;".equals(m.paramDescs[6]))
                && "Ljava/util/ArrayList;".equals(m.paramDescs[7]);
    }

    private static boolean callsMathMaxRecursive(
            DexScanner scanner,
            String ownerDesc,
            List<DexScanner.MethodInfo> ownerMethods,
            DexScanner.MethodInfo m,
            int depth) {
        for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(ownerDesc, m.name, m.paramDescs, "Ljava/lang/Math;")) {
            if ("max".equals(mr.name)) return true;
        }
        if (depth > 0) {
            for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(ownerDesc, m.name, m.paramDescs, ownerDesc)) {
                if ("Z".equals(mr.returnDesc) && mr.paramDescs.length <= 1) {
                    for (DexScanner.MethodInfo sub : ownerMethods) {
                        if (sub.name.equals(mr.name)
                                && java.util.Arrays.equals(sub.paramDescs, mr.paramDescs)
                                && "Z".equals(sub.returnDesc)
                                && callsMathMaxRecursive(scanner, ownerDesc, ownerMethods, sub, depth - 1)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean usesStringBuilderReplaceRecursive(
            DexScanner scanner,
            String ownerDesc,
            List<DexScanner.MethodInfo> ownerMethods,
            DexScanner.MethodInfo m,
            int depth) {
        for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(ownerDesc, m.name, m.paramDescs, "Ljava/lang/StringBuilder;")) {
            if ("replace".equals(mr.name) || "setCharAt".equals(mr.name)) return true;
        }
        if (depth > 0) {
            for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(ownerDesc, m.name, m.paramDescs, ownerDesc)) {
                if ("Ljava/lang/String;".equals(mr.returnDesc)) {
                    for (DexScanner.MethodInfo sub : ownerMethods) {
                        if (sub.name.equals(mr.name)
                                && java.util.Arrays.equals(sub.paramDescs, mr.paramDescs)
                                && "Ljava/lang/String;".equals(sub.returnDesc)
                                && usesStringBuilderReplaceRecursive(scanner, ownerDesc, ownerMethods, sub, depth - 1)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

}
