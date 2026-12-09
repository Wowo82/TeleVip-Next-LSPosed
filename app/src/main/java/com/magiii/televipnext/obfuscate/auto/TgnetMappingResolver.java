package com.magiii.televipnext.obfuscate.auto;

import com.magiii.televipnext.Class.ClassNames;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Resolves tgnet TL/ConnectionsManager/RPC and SQLite/MessagesStorage mappings.
 */
final class TgnetMappingResolver {

    private TgnetMappingResolver() {}

    static String extractConnectionsManagerTypes(MappingContext ctx, DexScanner scanner) {
        String cmDesc = DexScanner.javaToDesc(ClassNames.CONNECTIONS_MANAGER);
        DexScanner.MethodInfo bestSendReq = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(cmDesc)) {
            if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length >= 10
                    && "I".equals(m.paramDescs[5]) && "I".equals(m.paramDescs[6])
                    && "I".equals(m.paramDescs[7]) && "Z".equals(m.paramDescs[8]) && "I".equals(m.paramDescs[9])) {
                if ("sendRequestInternal".equals(m.name)) {
                    bestSendReq = m;
                    break;
                }
                if (bestSendReq == null || m.paramDescs.length > bestSendReq.paramDescs.length) {
                    bestSendReq = m;
                }
            }
        }
        if (bestSendReq == null) return null;
        ctx.addMethod("ConnectionsManager", "sendRequestInternal", bestSendReq.name);
        ctx.addClass(ClassNames.TL_OBJECT, bestSendReq.paramDescs[0]);
        ctx.addClass(ClassNames.REQUEST_DELEGATE, bestSendReq.paramDescs[1]);
        ctx.addClass(ClassNames.REQUEST_DELEGATE_TIMESTAMP, bestSendReq.paramDescs[2]);
        ctx.addClass(ClassNames.QUICK_ACK_DELEGATE, bestSendReq.paramDescs[3]);
        ctx.addClass(ClassNames.WRITE_TO_SOCKET_DELEGATE, bestSendReq.paramDescs[4]);
        for (DexScanner.MethodInfo rm : scanner.getMethods(bestSendReq.paramDescs[1])) {
            if (!rm.isStatic && "V".equals(rm.returnDesc) && rm.paramDescs.length == 2
                    && bestSendReq.paramDescs[0].equals(rm.paramDescs[0])) {
                ctx.addMethod("RequestDelegate", "run", rm.name);
                break;
            }
        }
        return bestSendReq.paramDescs[0];
    }

    static void resolveUserStringFields(MappingContext ctx, DexScanner scanner, String userDesc) {
        if (userDesc == null) return;
        // TL_user.readParams writes String fields in fixed MTProto wire order:
        // [0]=first_name, [1]=last_name, [2]=username, [3]=phone
        final boolean[] resolved = {false};
        scanner.findClassByPredicate(null, userDesc, (desc, fields, methods) -> {
            for (DexScanner.MethodInfo m : methods) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 2
                        && "Z".equals(m.paramDescs[1]) && m.getInsnsSize() > 250) {
                    List<String> strWrites = new ArrayList<>();
                    List<String> longWrites = new ArrayList<>();
                    List<String> listWrites = new ArrayList<>();
                    for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(desc, m.name, m.paramDescs, userDesc)) {
                        if ("Ljava/lang/String;".equals(wf.typeDesc) && !strWrites.contains(wf.name)) {
                            strWrites.add(wf.name);
                        } else if ("J".equals(wf.typeDesc) && !longWrites.contains(wf.name)) {
                            longWrites.add(wf.name);
                        } else if ("Ljava/util/ArrayList;".equals(wf.typeDesc) && !listWrites.contains(wf.name)) {
                            listWrites.add(wf.name);
                        }
                    }
                    if (strWrites.size() >= 4) {
                        if (!longWrites.isEmpty()) {
                            ctx.addField("TLRPC$User", "id", longWrites.get(0));
                        }
                        if (longWrites.size() >= 2) {
                            ctx.addField("TLRPC$User", "access_hash", longWrites.get(1));
                        }
                        ctx.addField("TLRPC$User", "first_name", strWrites.get(0));
                        ctx.addField("TLRPC$User", "last_name", strWrites.get(1));
                        ctx.addField("TLRPC$User", "username", strWrites.get(2));
                        ctx.addField("TLRPC$User", "phone", strWrites.get(3));
                        if (listWrites.size() >= 2) {
                            ctx.addField("TLRPC$User", "usernames", listWrites.get(1));
                        }
                        resolved[0] = true;
                        return true;
                    }
                }
            }
            return false;
        });
        if (resolved[0]) return;

        // Fallback: serializeToStream always reads id/access_hash and first_name..phone in wire order
        scanner.findClassByPredicate(null, (desc, fields, methods) -> {
            if (!userDesc.equals(scanner.getSuperClass(desc)) && !userDesc.equals(desc)) return false;
            for (DexScanner.MethodInfo m : methods) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1 && m.getInsnsSize() > 250) {
                    List<String> strReads = new ArrayList<>();
                    List<String> longReads = new ArrayList<>();
                    List<String> listReads = new ArrayList<>();
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(desc, m.name, m.paramDescs, userDesc)) {
                        if ("Ljava/lang/String;".equals(rf.typeDesc) && !strReads.contains(rf.name)) {
                            strReads.add(rf.name);
                        } else if ("J".equals(rf.typeDesc) && !longReads.contains(rf.name)) {
                            longReads.add(rf.name);
                        } else if ("Ljava/util/ArrayList;".equals(rf.typeDesc) && !listReads.contains(rf.name)) {
                            listReads.add(rf.name);
                        }
                    }
                    if (strReads.size() >= 4) {
                        if (!longReads.isEmpty()) {
                            ctx.addField("TLRPC$User", "id", longReads.get(0));
                        }
                        if (longReads.size() >= 2) {
                            ctx.addField("TLRPC$User", "access_hash", longReads.get(1));
                        }
                        ctx.addField("TLRPC$User", "first_name", strReads.get(0));
                        ctx.addField("TLRPC$User", "last_name", strReads.get(1));
                        ctx.addField("TLRPC$User", "username", strReads.get(2));
                        ctx.addField("TLRPC$User", "phone", strReads.get(3));
                        if (listReads.size() >= 2) {
                            ctx.addField("TLRPC$User", "usernames", listReads.get(1));
                        }
                        return true;
                    }
                }
            }
            return false;
        });
    }

    static void resolveUserContactFields(MappingContext ctx, DexScanner scanner, String userDesc) {
        if (userDesc == null || MappingContext.hasFieldNamed(scanner, userDesc, "mutual_contact")) {
            return;
        }
        scanner.findClassByPredicate(null, (desc, fields, methods) -> {
            if (!userDesc.equals(scanner.getSuperClass(desc)) && !userDesc.equals(desc)) return false;
            for (DexScanner.MethodInfo m : methods) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1 && m.getInsnsSize() > 250) {
                    List<String> boolReads = new ArrayList<>();
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(desc, m.name, m.paramDescs, userDesc)) {
                        if ("Z".equals(rf.typeDesc) && !boolReads.contains(rf.name)) {
                            boolReads.add(rf.name);
                        }
                    }
                    if (boolReads.size() >= 5) {
                        ctx.addField("TLRPC$User", "self", boolReads.get(0));
                        ctx.addField("TLRPC$User", "contact", boolReads.get(1));
                        ctx.addField("TLRPC$User", "mutual_contact", boolReads.get(2));
                        ctx.addField("TLRPC$User", "deleted", boolReads.get(3));
                        ctx.addField("TLRPC$User", "bot", boolReads.get(4));
                        return true;
                    }
                }
            }
            return false;
        });
    }

    static void resolveObfuscatedTgnetBase(MappingContext ctx, DexScanner scanner, String msgObjDesc, String chatActDesc) {
        String tlObjectDesc = ctx.resolvedDescOrRaw(ClassNames.TL_OBJECT);
        String rawMsgDesc = DexScanner.javaToDesc(ClassNames.MESSAGE);
        boolean needMsgResolve = !MappingContext.hasClass(scanner, rawMsgDesc) || !MappingContext.hasFieldNamed(scanner, rawMsgDesc, "flags");
        if (needMsgResolve && msgObjDesc != null && tlObjectDesc != null) {
            String bestMsgOwnerField = null;
            String bestMsgDesc = null;
            String bestDeserName = null;
            if (MappingContext.hasClass(scanner, rawMsgDesc)) {
                bestMsgDesc = rawMsgDesc;
                bestDeserName = MappingContext.hasMethodNamed(scanner, rawMsgDesc, "TLdeserialize") ? "TLdeserialize" : null;
            } else {
                int bestFieldCount = 0;
                for (DexScanner.FieldInfo f : scanner.getFields(msgObjDesc)) {
                    if (f.isStatic || !scanner.isSubclassOf(f.typeDesc, tlObjectDesc)) continue;
                    List<DexScanner.FieldInfo> tFields = scanner.getFields(f.typeDesc);
                    if (tFields.size() < 50 || tFields.size() <= bestFieldCount) continue;
                    for (DexScanner.MethodInfo tm : scanner.getMethods(f.typeDesc)) {
                        if (tm.isStatic && f.typeDesc.equals(tm.returnDesc) && tm.paramDescs.length == 3
                                && "I".equals(tm.paramDescs[1]) && "Z".equals(tm.paramDescs[2])) {
                            bestFieldCount = tFields.size();
                            bestMsgOwnerField = f.name;
                            bestMsgDesc = f.typeDesc;
                            bestDeserName = tm.name;
                            break;
                        }
                    }
                }
            }
            if (bestMsgDesc != null) {
                ctx.addClass(ClassNames.MESSAGE, bestMsgDesc);
                if (bestMsgOwnerField != null) {
                    ctx.addField("MessageObject", "messageOwner", bestMsgOwnerField);
                }
                if (bestDeserName != null) {
                    ctx.addMethod("TLRPC$Message", "TLdeserialize", bestDeserName);
                }

                // TLRPC$Message#readAttachPath: instance (?, J) -> V (writes message="", then attachPath=trim())
                String attachPathCandidate = null;
                for (DexScanner.MethodInfo mm : scanner.getMethods(bestMsgDesc)) {
                    if (!mm.isStatic && "V".equals(mm.returnDesc) && mm.paramDescs.length == 2
                            && "J".equals(mm.paramDescs[1])) {
                        ctx.addMethod("TLRPC$Message", "readAttachPath", mm.name);
                        for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(bestMsgDesc, mm.name, mm.paramDescs, bestMsgDesc)) {
                            if ("Ljava/lang/String;".equals(wf.typeDesc)) {
                                attachPathCandidate = wf.name;
                            }
                        }
                        break;
                    }
                }
                if (attachPathCandidate != null) {
                    ctx.addField("TLRPC$Message", "attachPath", attachPathCandidate);
                }

                // Resolve TLRPC$Message fields (flags, id, from_id, peer_id, date, message) from TL_message_secret readParams
                final String msgDescFinal = bestMsgDesc;
                final String tlObjFinal = tlObjectDesc;
                final String[] peerDescHolder = new String[1];
                for (DexScanner.FieldInfo f : scanner.getFields(msgDescFinal)) {
                    if (!f.isStatic && scanner.isSubclassOf(f.typeDesc, tlObjFinal)) {
                        List<DexScanner.FieldInfo> pfs = scanner.getFields(f.typeDesc);
                        int longs = 0;
                        for (DexScanner.FieldInfo pf : pfs) {
                            if (!pf.isStatic && "J".equals(pf.typeDesc)) longs++;
                        }
                        if (longs == 3 && pfs.size() <= 5) {
                            peerDescHolder[0] = f.typeDesc;
                            break;
                        }
                    }
                }
                if (peerDescHolder[0] != null) {
                    ctx.addClass("org.telegram.tgnet.TLRPC$Peer", peerDescHolder[0]);
                }

                scanner.findClassByPredicate(null, msgDescFinal, (desc, fields, methods) -> {
                    for (DexScanner.MethodInfo m : methods) {
                        if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 2
                                && "Z".equals(m.paramDescs[1]) && m.getInsnsSize() >= 100 && m.getInsnsSize() <= 250) {
                            List<DexScanner.FieldInfo> wfs = scanner.getWrittenFieldsInMethod(desc, m.name, m.paramDescs, msgDescFinal);
                            List<String> ints = new ArrayList<>();
                            List<String> peers = new ArrayList<>();
                            String firstStr = null;
                            for (DexScanner.FieldInfo wf : wfs) {
                                if ("I".equals(wf.typeDesc) && !ints.contains(wf.name)) {
                                    ints.add(wf.name);
                                } else if (peerDescHolder[0] != null && peerDescHolder[0].equals(wf.typeDesc) && !peers.contains(wf.name)) {
                                    peers.add(wf.name);
                                } else if ("Ljava/lang/String;".equals(wf.typeDesc) && firstStr == null) {
                                    firstStr = wf.name;
                                }
                            }
                            if (ints.size() >= 3 && peers.size() >= 2 && firstStr != null) {
                                ctx.addField("TLRPC$Message", "flags", ints.get(0));
                                ctx.addField("TLRPC$Message", "id", ints.get(1));
                                ctx.addField("TLRPC$Message", "date", ints.get(2));
                                ctx.addField("TLRPC$Message", "from_id", peers.get(0));
                                ctx.addField("TLRPC$Message", "peer_id", peers.get(1));
                                ctx.addField("TLRPC$Message", "message", firstStr);
                                return true;
                            }
                        }
                    }
                    return false;
                });

                // Resolve TLRPC$Message#ttl via method containing 0x7FFFFFFF (Integer.MAX_VALUE)
                String ttlField = null;
                if (chatActDesc != null) {
                    for (DexScanner.MethodInfo m : scanner.getMethods(chatActDesc)) {
                        if (!m.isStatic && m.paramDescs.length == 1 && msgObjDesc.equals(m.paramDescs[0])
                                && m.containsConstInt(0x7FFFFFFF)) {
                            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(chatActDesc, m.name, m.paramDescs, bestMsgDesc)) {
                                if ("I".equals(rf.typeDesc)) {
                                    ttlField = rf.name;
                                    break;
                                }
                            }
                            if (ttlField != null) break;
                        }
                    }
                }
                if (ttlField == null) {
                    for (DexScanner.MethodInfo m : scanner.getMethods(msgObjDesc)) {
                        if (m.containsConstInt(0x7FFFFFFF)) {
                            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(msgObjDesc, m.name, m.paramDescs, bestMsgDesc)) {
                                if ("I".equals(rf.typeDesc)) {
                                    ttlField = rf.name;
                                    break;
                                }
                            }
                            if (ttlField != null) break;
                        }
                    }
                }
                if (ttlField != null) {
                    ctx.addField("TLRPC$Message", "ttl", ttlField);
                }

                // Resolve TLRPC$Message#media + TLRPC$MessageMedia (unique >=40-field TLObject field != TLRPC$Message)
                for (DexScanner.FieldInfo f : scanner.getFields(bestMsgDesc)) {
                    if (!f.isStatic && !bestMsgDesc.equals(f.typeDesc)
                            && scanner.isSubclassOf(f.typeDesc, tlObjectDesc)
                            && scanner.getFields(f.typeDesc).size() >= 40) {
                        ctx.addField("TLRPC$Message", "media", f.name);
                        ctx.addClass("org.telegram.tgnet.TLRPC$MessageMedia", f.typeDesc);
                        break;
                    }
                }

                // Resolve TLRPC$Message fields (out, noforwards, via_bot_id, grouped_id, entities, post_author)
                // from the largest TL_message.readParams across all subclasses (including multi-hop subclasses under R8)
                final int[] bestMsgReadInsns = {0};
                final List<DexScanner.FieldInfo>[] bestMsgReadWrites = new List[1];
                scanner.findClassByPredicate(null, (desc, fields, methods) -> {
                    if (!scanner.isSubclassOf(desc, msgDescFinal)) return false;
                    for (DexScanner.MethodInfo m : methods) {
                        if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 2
                                && "Z".equals(m.paramDescs[1]) && m.getInsnsSize() > 300
                                && m.getInsnsSize() > bestMsgReadInsns[0]) {
                            List<DexScanner.FieldInfo> wfs = scanner.getWrittenFieldsInMethod(desc, m.name, m.paramDescs, msgDescFinal);
                            List<String> longs = new ArrayList<>();
                            List<String> bools = new ArrayList<>();
                            for (DexScanner.FieldInfo wf : wfs) {
                                if ("J".equals(wf.typeDesc) && !longs.contains(wf.name)) {
                                    longs.add(wf.name);
                                } else if ("Z".equals(wf.typeDesc) && !bools.contains(wf.name)) {
                                    bools.add(wf.name);
                                }
                            }
                            if (longs.size() >= 3 && bools.size() >= 10) {
                                bestMsgReadInsns[0] = m.getInsnsSize();
                                bestMsgReadWrites[0] = wfs;
                            }
                        }
                    }
                    return false;
                });
                if (bestMsgReadWrites[0] != null) {
                    List<String> longs = new ArrayList<>();
                    List<String> bools = new ArrayList<>();
                    String entitiesField = null;
                    String postAuthorField = null;
                    for (DexScanner.FieldInfo wf : bestMsgReadWrites[0]) {
                        if ("J".equals(wf.typeDesc) && !longs.contains(wf.name)) {
                            longs.add(wf.name);
                        } else if ("Z".equals(wf.typeDesc) && !bools.contains(wf.name)) {
                            bools.add(wf.name);
                        } else if (entitiesField == null && "Ljava/util/ArrayList;".equals(wf.typeDesc)) {
                            entitiesField = wf.name;
                        } else if (entitiesField != null && postAuthorField == null
                                && "Ljava/lang/String;".equals(wf.typeDesc)) {
                            postAuthorField = wf.name;
                        }
                    }
                    if (longs.size() >= 3) {
                        ctx.addField("TLRPC$Message", "via_bot_id", longs.get(0));
                        ctx.addField("TLRPC$Message", "grouped_id", longs.get(2));
                    }
                    if (bools.size() >= 10) {
                        ctx.addField("TLRPC$Message", "out", bools.get(0));
                        ctx.addField("TLRPC$Message", "noforwards", bools.get(9));
                    }
                    if (entitiesField != null) {
                        ctx.addField("TLRPC$Message", "entities", entitiesField);
                    }
                    if (postAuthorField != null) {
                        ctx.addField("TLRPC$Message", "post_author", postAuthorField);
                    }
                }

                resolveMessageFwdHeader(ctx, scanner, bestMsgDesc, tlObjectDesc, null, null);
            }
        }
    }

    static void resolveMessageFwdHeader(
            MappingContext ctx,
            DexScanner scanner,
            String msgDesc,
            String tlObjectDesc,
            String fwdFromFieldHint,
            String fwdHeaderDescHint) {
        if (msgDesc == null) return;
        String resolvedFwdField = fwdFromFieldHint;
        String resolvedFwdDesc = fwdHeaderDescHint;

        if (resolvedFwdDesc == null) {
            for (DexScanner.FieldInfo f : scanner.getFields(msgDesc)) {
                if (f.isStatic) continue;
                if (resolvedFwdField != null && resolvedFwdField.equals(f.name)) {
                    resolvedFwdDesc = f.typeDesc;
                    break;
                }
                if (tlObjectDesc != null && !scanner.isSubclassOf(f.typeDesc, tlObjectDesc)) continue;
                List<DexScanner.FieldInfo> hfs = scanner.getFields(f.typeDesc);
                int ints = 0, strs = 0, peers = 0, bools = 0;
                for (DexScanner.FieldInfo hf : hfs) {
                    if (hf.isStatic) continue;
                    if ("I".equals(hf.typeDesc)) ints++;
                    else if ("Ljava/lang/String;".equals(hf.typeDesc)) strs++;
                    else if ("Z".equals(hf.typeDesc)) bools++;
                    else peers++;
                }
                if (ints >= 3 && strs >= 2 && peers >= 2 && bools >= 2) {
                    resolvedFwdField = f.name;
                    resolvedFwdDesc = f.typeDesc;
                    break;
                }
            }
        }

        if (resolvedFwdField != null) {
            ctx.addField("TLRPC$Message", "fwd_from", resolvedFwdField);
        }
        if (resolvedFwdDesc == null) return;
        ctx.addClass(ClassNames.MESSAGE_FWD_HEADER, resolvedFwdDesc);

        final String fwdDescFinal = resolvedFwdDesc;
        final String peerDescFinal = ctx.resolvedDescOrRaw("org.telegram.tgnet.TLRPC$Peer");
        final String[] dateFieldHolder = new String[1];
        final String[] fromIdFieldHolder = new String[1];
        final String[] fromNameFieldHolder = new String[1];
        final String[] postAuthorFieldHolder = new String[1];
        scanner.findClassByPredicate(null, (sd, sfs, sms) -> {
            if (!fwdDescFinal.equals(sd) && !scanner.isSubclassOf(sd, fwdDescFinal)) return false;
            for (DexScanner.MethodInfo sm : sms) {
                if (!sm.isStatic && "V".equals(sm.returnDesc) && sm.paramDescs.length == 2
                        && "Z".equals(sm.paramDescs[1]) && sm.getInsnsSize() > 30) {
                    List<DexScanner.FieldInfo> wf = scanner.getWrittenFieldsInMethod(sd, sm.name, sm.paramDescs, fwdDescFinal);
                    List<String> wInts = new ArrayList<>();
                    List<String> wPeers = new ArrayList<>();
                    List<String> wStrs = new ArrayList<>();
                    for (DexScanner.FieldInfo wi : wf) {
                        if ("I".equals(wi.typeDesc) && !wInts.contains(wi.name)) {
                            wInts.add(wi.name);
                        } else if (peerDescFinal != null && peerDescFinal.equals(wi.typeDesc) && !wPeers.contains(wi.name)) {
                            wPeers.add(wi.name);
                        } else if ("Ljava/lang/String;".equals(wi.typeDesc) && !wStrs.contains(wi.name)) {
                            wStrs.add(wi.name);
                        }
                    }
                    if (wInts.size() >= 2) {
                        dateFieldHolder[0] = wInts.contains("date") ? "date" : wInts.get(1);
                        if (!wPeers.isEmpty()) {
                            fromIdFieldHolder[0] = wPeers.contains("from_id") ? "from_id" : wPeers.get(0);
                        }
                        if (!wStrs.isEmpty()) {
                            fromNameFieldHolder[0] = wStrs.contains("from_name") ? "from_name" : wStrs.get(0);
                        }
                        if (wStrs.size() >= 2) {
                            postAuthorFieldHolder[0] = wStrs.contains("post_author") ? "post_author" : wStrs.get(1);
                        }
                        return true;
                    }
                }
            }
            return false;
        });
        if (dateFieldHolder[0] == null) {
            for (DexScanner.FieldInfo hf : scanner.getFields(resolvedFwdDesc)) {
                if (!hf.isStatic && "I".equals(hf.typeDesc) && "date".equals(hf.name)) {
                    dateFieldHolder[0] = "date";
                    break;
                }
            }
        }
        if (dateFieldHolder[0] != null) {
            ctx.addField("TLRPC$MessageFwdHeader", "date", dateFieldHolder[0]);
        }
        if (fromIdFieldHolder[0] != null) {
            ctx.addField("TLRPC$MessageFwdHeader", "from_id", fromIdFieldHolder[0]);
        }
        if (fromNameFieldHolder[0] != null) {
            ctx.addField("TLRPC$MessageFwdHeader", "from_name", fromNameFieldHolder[0]);
        }
        if (postAuthorFieldHolder[0] != null) {
            ctx.addField("TLRPC$MessageFwdHeader", "post_author", postAuthorFieldHolder[0]);
        }
    }

    static String resolveObfuscatedTgnetConstructors(MappingContext ctx, DexScanner scanner, String tlObjectDesc) {
        if (tlObjectDesc == null) return null;
        Map<Integer, String> ctorTargets = new HashMap<>();
        ctorTargets.put(0xa20db0e5, ClassNames.TL_UPDATE_DELETE_MESSAGES);
        ctorTargets.put(0xc32d5b12, ClassNames.TL_UPDATE_DELETE_CHANNEL_MESSAGES);
        ctorTargets.put(0x6628562c, ClassNames.TL_ACCOUNT_UPDATE_STATUS);
        ctorTargets.put(0x0e306d3a, ClassNames.TL_MESSAGES_READ_HISTORY);
        ctorTargets.put(0xcc104937, ClassNames.TL_CHANNELS_READ_HISTORY);
        ctorTargets.put(0x84d19185, ClassNames.TL_MESSAGES_AFFECTED);
        ctorTargets.put(0xb45c69d1, ClassNames.TL_MESSAGES_AFFECTED_HISTORY);
        ctorTargets.put(0x27bcbbfc, ClassNames.TL_INPUT_PEER_CHANNEL);
        ctorTargets.put(0x7f4b690a, ClassNames.TL_MESSAGES_READ_ENCRYPTED_HISTORY);
        ctorTargets.put(0xf731a9f4, ClassNames.TL_MESSAGES_READ_DISCUSSION);
        ctorTargets.put(0x36a73f77, ClassNames.TL_MESSAGES_READ_MESSAGE_CONTENTS);
        ctorTargets.put(0xeab5dc38, ClassNames.TL_CHANNELS_READ_MESSAGE_CONTENTS);
        ctorTargets.put(0x36e5bf4d, ClassNames.TL_MESSAGES_READ_MENTIONS);
        ctorTargets.put(0x9ec44f93, ClassNames.TL_MESSAGES_READ_REACTIONS);
        ctorTargets.put(0x1720b4d8, ClassNames.TL_MESSAGES_READ_POLL_VOTES);
        ctorTargets.put(0xba4a3b5b, ClassNames.TL_MESSAGES_READ_SAVED_HISTORY);
        ctorTargets.put(0x58943ee2, ClassNames.TL_MESSAGES_SET_TYPING);
        ctorTargets.put(0x791451ed, ClassNames.TL_MESSAGES_SET_ENCRYPTED_TYPING);
        ctorTargets.put(0xa556dac8, ClassNames.TL_STORIES_READ_STORIES);
        ctorTargets.put(0xb2028afb, ClassNames.TL_STORIES_INCREMENT_STORY_VIEWS);
        ctorTargets.put(0x8f9e6898, ClassNames.TL_STORIES_SEND_STORY);
        ctorTargets.put(0x3d6ce850, ClassNames.TL_MESSAGES_GET_SPONSORED_MESSAGES);
        ctorTargets.put(0x9bd2f439, ClassNames.TL_MESSAGES_GET_SPONSORED_MESSAGES);
        ctorTargets.put(0xec210fbf, ClassNames.TL_MESSAGES_GET_SPONSORED_MESSAGES);
        ctorTargets.put(0xb6c8c393, ClassNames.TL_CONTACTS_GET_SPONSORED_PEERS);
        ctorTargets.put(0xdfd14005, "org.telegram.tgnet.TLRPC$TL_messages_editMessage");
        ctorTargets.put(0xe40370a3, ClassNames.TL_UPDATE_EDIT_MESSAGE);
        ctorTargets.put(0xe403abec, ClassNames.TL_UPDATE_EDIT_MESSAGE);
        ctorTargets.put(0x1b3f4df7, ClassNames.TL_UPDATE_EDIT_CHANNEL_MESSAGE);
        ctorTargets.put(0xfef48f62, ClassNames.TL_MESSAGES_SEND_MESSAGE);
        ctorTargets.put(0x545cd15a, ClassNames.TL_MESSAGES_SEND_MESSAGE);
        ctorTargets.put(0x983f9745, ClassNames.TL_MESSAGES_SEND_MESSAGE);
        ctorTargets.put(0xfe05dc9a, ClassNames.TL_MESSAGES_SEND_MESSAGE);
        ctorTargets.put(0x0330e77f, ClassNames.TL_MESSAGES_SEND_MEDIA);
        ctorTargets.put(0x7852834e, ClassNames.TL_MESSAGES_SEND_MEDIA);
        ctorTargets.put(0xac55d9c1, ClassNames.TL_MESSAGES_SEND_MEDIA);
        ctorTargets.put(0xd30d78d4, ClassNames.TL_MESSAGES_SEND_REACTION);
        ctorTargets.put(0x58bbcb50, ClassNames.TL_MESSAGES_SEND_PAID_REACTION);
        ctorTargets.put(0x1bf89d74, ClassNames.TL_MESSAGES_SEND_MULTI_MEDIA);
        ctorTargets.put(0x37b74355, ClassNames.TL_MESSAGES_SEND_MULTI_MEDIA);
        ctorTargets.put(0xcc0110cb, ClassNames.TL_MESSAGES_SEND_MULTI_MEDIA);
        ctorTargets.put(0x725afbbc, ClassNames.TL_CONTACTS_RESOLVE_USERNAME);
        ctorTargets.put(0xf93ccba3, ClassNames.TL_CONTACTS_RESOLVE_USERNAME);
        ctorTargets.put(0x7f077ad9, ClassNames.TL_CONTACTS_RESOLVED_PEER);
        ctorTargets.put(0x4423e6c5, ClassNames.TL_MESSAGES_GET_HISTORY);
        ctorTargets.put(0x416cbc0c, ClassNames.TL_CHANNELS_JOIN_CHANNEL);
        ctorTargets.put(0x24b524c5, ClassNames.TL_CHANNELS_JOIN_CHANNEL);
        ctorTargets.put(0xf35aec28, ClassNames.TL_INPUT_CHANNEL);
        ctorTargets.put(0xa5eec345, ClassNames.TL_MESSAGES_TRANSLATE_TEXT);
        ctorTargets.put(0x33db32f8, ClassNames.TL_MESSAGES_TRANSLATE_RESULT);
        ctorTargets.put(0x1a542004, ClassNames.TL_MESSAGES_TRANSLATE_RICH_MESSAGE);
        ctorTargets.put(0x4203998f, ClassNames.TL_MESSAGES_TRANSLATED_RICH_MESSAGE);
        ctorTargets.put(0x751f3146, ClassNames.TL_TEXT_WITH_ENTITIES);
        ctorTargets.put(0xc4b9f9bb, ClassNames.TL_ERROR);
        ctorTargets.put(0xa731e257, ClassNames.TL_MESSAGES_TOGGLE_DIALOG_PIN);
        ctorTargets.put(0x3b1adf37, ClassNames.TL_MESSAGES_REORDER_PINNED_DIALOGS);
        ctorTargets.put(0xa0f4cb4f, ClassNames.TL_MESSAGES_GET_DIALOGS);
        ctorTargets.put(0xd6b94df2, ClassNames.TL_MESSAGES_GET_PINNED_DIALOGS);
        ctorTargets.put(0xe470bcfd, ClassNames.TL_MESSAGES_GET_PEER_DIALOGS);
        ctorTargets.put(0x3371c354, ClassNames.TL_MESSAGES_PEER_DIALOGS);
        ctorTargets.put(0xa749f3e5, ClassNames.TL_MESSAGES_PEER_DIALOGS);
        ctorTargets.put(0x03173d78, ClassNames.TL_UPDATES_GET_CHANNEL_DIFFERENCE);
        ctorTargets.put(0xa4bcc6fe, ClassNames.TL_UPDATES_CHANNEL_DIFFERENCE_TOO_LONG);
        ctorTargets.put(0x15b37781, ClassNames.TL_UPDATES_CHANNEL_DIFFERENCE_TOO_LONG);
        ctorTargets.put(0x08736a09, ClassNames.TL_CHANNELS_GET_FULL_CHANNEL);
        ctorTargets.put(0xe5d7d19c, ClassNames.TL_MESSAGES_CHAT_FULL);
        ctorTargets.put(0x9c974fdf, ClassNames.TL_UPDATE_READ_HISTORY_INBOX);
        ctorTargets.put(0x9e84bc99, ClassNames.TL_UPDATE_READ_HISTORY_INBOX);
        ctorTargets.put(0x922e6e10, ClassNames.TL_UPDATE_READ_CHANNEL_INBOX);
        ctorTargets.put(0xb08f922a, ClassNames.TL_MESSAGES_DELETE_HISTORY);
        ctorTargets.put(0xf836aa95, ClassNames.TL_CHANNELS_LEAVE_CHANNEL);
        ctorTargets.put(0x71bd134c, ClassNames.TLRPC_TL_DIALOG_FOLDER);

        // Peer, InputPeer, Dialog, Document, UserFull, Photo, ReplyHeader, InputUser & Entity concrete subtypes
        final String PEER_USER_KEY = "_TL_peerUser";
        final String PEER_CHAT_KEY = "_TL_peerChat";
        final String PEER_CHANNEL_KEY = "_TL_peerChannel";
        final String INPUT_PEER_USER_KEY = "_TL_inputPeerUser";
        final String INPUT_PEER_CHAT_KEY = "_TL_inputPeerChat";
        final String TL_DIALOG_KEY = "_TL_dialog";
        final String TL_MESSAGES_DIALOGS_KEY = "_TL_messages_dialogs";
        final String TL_CHANNEL_FULL_KEY = "_TL_channelFull";
        final String TL_USER_FULL_134_KEY = "_TL_userFull_134";
        final String TL_USER_FULL_132_KEY = "_TL_userFull_132";
        final String TL_USER_FULL_OLD_KEY = "_TL_userFull_old";
        final String TL_PHOTO_KEY = "_TL_photo";
        final String TL_REPLY_HEADER_NEW_KEY = "_TL_messageReplyHeader_new";
        final String TL_REPLY_HEADER_OLD_KEY = "_TL_messageReplyHeader_old";
        final String TL_INPUT_USER_KEY = "_TL_inputUser";
        ctorTargets.put(0x59511722, PEER_USER_KEY);
        ctorTargets.put(0x36c6019a, PEER_CHAT_KEY);
        ctorTargets.put(0xa2a5371e, PEER_CHANNEL_KEY);
        ctorTargets.put(0xdde8a54c, INPUT_PEER_USER_KEY);
        ctorTargets.put(0x35a95cb9, INPUT_PEER_CHAT_KEY);
        ctorTargets.put(0xd58a08c6, TL_DIALOG_KEY);
        ctorTargets.put(0xfc89f7f3, TL_DIALOG_KEY);
        ctorTargets.put(0x15ba6c40, TL_MESSAGES_DIALOGS_KEY);
        ctorTargets.put(0x2dfdd993, TL_MESSAGES_DIALOGS_KEY);
        ctorTargets.put(0x71e094f3, TL_MESSAGES_DIALOGS_KEY);
        ctorTargets.put(0xd1747044, TL_MESSAGES_DIALOGS_KEY);
        ctorTargets.put(0xc4c4dd40, TL_CHANNEL_FULL_KEY);
        ctorTargets.put(0x8fd4c4d8, ClassNames.TLRPC_TL_DOCUMENT);
        ctorTargets.put(0x12c774ad, TL_USER_FULL_134_KEY);
        ctorTargets.put(0xb90c2afd, TL_USER_FULL_132_KEY);
        ctorTargets.put(0xa02bc13e, TL_USER_FULL_OLD_KEY);
        ctorTargets.put(0xcc997720, TL_USER_FULL_OLD_KEY);
        ctorTargets.put(0x262135a4, TL_USER_FULL_OLD_KEY);
        ctorTargets.put(0xfb197a65, TL_PHOTO_KEY);
        ctorTargets.put(0x75c78e60, ClassNames.TLRPC_TL_PHOTO_SIZE);
        ctorTargets.put(0xfa3efb95, ClassNames.TLRPC_TL_PHOTO_SIZE_PROGRESSIVE);
        ctorTargets.put(0xb4073647, ClassNames.TLRPC_TL_USERNAME);
        ctorTargets.put(0xddb5ab75, TL_REPLY_HEADER_NEW_KEY);
        ctorTargets.put(0xafbc09db, TL_REPLY_HEADER_OLD_KEY);
        ctorTargets.put(0xf21158c6, TL_INPUT_USER_KEY);
        ctorTargets.put(0xf7c1b13f, ClassNames.TLRPC_TL_INPUT_USER_SELF);
        ctorTargets.put(0x826f8b60, ClassNames.TLRPC_TL_MESSAGE_ENTITY_ITALIC);
        ctorTargets.put(0xbd610bc9, ClassNames.TLRPC_TL_MESSAGE_ENTITY_BOLD);
        ctorTargets.put(0xf1ccaaac, ClassNames.TLRPC_TL_MESSAGE_ENTITY_BLOCKQUOTE);
        ctorTargets.put(0x76a6d327, ClassNames.TLRPC_TL_MESSAGE_ENTITY_TEXT_URL);
        ctorTargets.put(0x208e68c9, ClassNames.TLRPC_TL_INPUT_MESSAGE_ENTITY_MENTION_NAME);
        ctorTargets.put(0xcab35e18, ClassNames.TLRPC_TL_USER_CONTACT_OLD2);
        ctorTargets.put(0x43c57c48, ClassNames.TLRPC_TL_DOCUMENT_ATTRIBUTE_VIDEO);
        ctorTargets.put(0x9852f9c6, ClassNames.TLRPC_TL_DOCUMENT_ATTRIBUTE_AUDIO);
        ctorTargets.put(0x11b58939, ClassNames.TLRPC_TL_DOCUMENT_ATTRIBUTE_ANIMATED);
        ctorTargets.put(0x6319d612, ClassNames.TLRPC_TL_DOCUMENT_ATTRIBUTE_STICKER);

        Map<String, String> found = new HashMap<>();
        Map<String, Integer> targetMatchedCtor = new HashMap<>();
        Map<String, List<String>> descToTargets = new HashMap<>();
        scanner.findClassByPredicate(null, (desc, fields, methods) -> {
            if (!scanner.isSubclassOf(desc, tlObjectDesc)) return false;
            boolean hasNamedSerialize = false;
            for (DexScanner.MethodInfo m : methods) {
                if (m.codeOff != 0 && !m.isStatic && "V".equals(m.returnDesc)
                        && m.paramDescs.length == 1 && "serializeToStream".equals(m.name)) {
                    hasNamedSerialize = true;
                    break;
                }
            }
            for (DexScanner.MethodInfo m : methods) {
                if (m.codeOff == 0 || m.isStatic || !"V".equals(m.returnDesc)
                        || m.paramDescs.length != 1 || m.name.startsWith("<")) {
                    continue;
                }
                if (hasNamedSerialize && !"serializeToStream".equals(m.name)) {
                    continue;
                }
                for (Map.Entry<Integer, String> e : ctorTargets.entrySet()) {
                    if (m.containsConstInt(e.getKey())) {
                        String target = e.getValue();
                        found.putIfAbsent(target, desc);
                        targetMatchedCtor.putIfAbsent(target, e.getKey());
                        List<String> list = descToTargets.computeIfAbsent(desc, k -> new ArrayList<>());
                        if (!list.contains(target)) {
                            list.add(target);
                        }
                    }
                }
            }
            return false;
        });

        // Resolve R8 horizontal class merges: attach discriminator when switched, or fail-closed otherwise
        Map<String, TlMergeProbe> probeCache = new HashMap<>();
        for (Map.Entry<String, String> e : found.entrySet()) {
            String key = e.getKey();
            if (key.startsWith("_")) continue;
            String desc = e.getValue();
            Integer matchedCtor = targetMatchedCtor.get(key);

            TlMergeProbe probe = probeCache.get(desc);
            if (probe == null && !probeCache.containsKey(desc)) {
                probe = probeTlMerge(scanner, desc, matchedCtor);
                probeCache.put(desc, probe);
            }

            List<String> targets = descToTargets.get(desc);
            boolean hasMultipleTargets = targets != null && targets.size() > 1;
            boolean isMerged = (probe != null && (probe.switchInfo != null || probe.distinctCtors > 1))
                    || hasMultipleTargets;

            if (!isMerged) {
                ctx.addClass(key, desc);
            } else if (probe != null && probe.switchInfo != null && matchedCtor != null) {
                Integer discVal = probe.switchInfo.ctorToDisc.get(matchedCtor);
                if (discVal != null) {
                    ctx.addClass(key, desc);
                    ctx.addTlDiscriminator(key, probe.switchInfo.discriminatorField, discVal);
                }
            }
        }

        // Resolve TLRPC$Peer (user_id, chat_id, channel_id) via serializeToStream on TL_peer* subclasses
        String peerDesc = ctx.classMap.containsKey("org.telegram.tgnet.TLRPC$Peer")
                ? DexScanner.javaToDesc(ctx.classMap.get("org.telegram.tgnet.TLRPC$Peer"))
                : (found.get(PEER_USER_KEY) != null ? scanner.getSuperClass(found.get(PEER_USER_KEY)) : null);
        if (peerDesc != null) {
            ctx.addClass("org.telegram.tgnet.TLRPC$Peer", peerDesc);
            ctx.addField("TLRPC$Peer", "user_id", MappingContext.findFirstReadLongField(scanner, found.get(PEER_USER_KEY), peerDesc));
            ctx.addField("TLRPC$Peer", "chat_id", MappingContext.findFirstReadLongField(scanner, found.get(PEER_CHAT_KEY), peerDesc));
            ctx.addField("TLRPC$Peer", "channel_id", MappingContext.findFirstReadLongField(scanner, found.get(PEER_CHANNEL_KEY), peerDesc));
        }

        // Resolve TLRPC$InputPeer (user_id, chat_id, channel_id, access_hash) via serializeToStream on TL_inputPeer* subclasses
        String inputPeerChannelDesc = found.get(ClassNames.TL_INPUT_PEER_CHANNEL);
        String inputPeerDesc = inputPeerChannelDesc != null
                ? scanner.getSuperClass(inputPeerChannelDesc)
                : (found.get(INPUT_PEER_USER_KEY) != null ? scanner.getSuperClass(found.get(INPUT_PEER_USER_KEY)) : null);
        if (inputPeerDesc != null) {
            ctx.addClass("org.telegram.tgnet.TLRPC$InputPeer", inputPeerDesc);
            ctx.addField("TLRPC$InputPeer", "user_id", MappingContext.findFirstReadLongField(scanner, found.get(INPUT_PEER_USER_KEY), inputPeerDesc));
            ctx.addField("TLRPC$InputPeer", "chat_id", MappingContext.findFirstReadLongField(scanner, found.get(INPUT_PEER_CHAT_KEY), inputPeerDesc));
            ctx.addField("TLRPC$InputPeer", "channel_id", MappingContext.findFirstReadLongField(scanner, inputPeerChannelDesc, inputPeerDesc));
            String accessHashField = MappingContext.hasFieldNamed(scanner, inputPeerDesc, "access_hash")
                    ? "access_hash"
                    : findNthReadFieldInSerialize(scanner, inputPeerChannelDesc, inputPeerDesc, "J", 1);
            if (accessHashField != null) {
                ctx.addField("TLRPC$InputPeer", "access_hash", accessHashField);
            }
        }

        // Resolve TL_stories_sendStory (flags, peer, period) via serializeToStream wire order
        String sendStoryDesc = ctx.classMap.containsKey(ClassNames.TL_STORIES_SEND_STORY)
                ? found.get(ClassNames.TL_STORIES_SEND_STORY) : null;
        if (sendStoryDesc != null) {
            resolveSendStoryFields(ctx, scanner, sendStoryDesc, inputPeerDesc);
        }

        // Resolve TL_contacts_resolveUsername, TL_contacts_resolvedPeer, TL_messages_getHistory fields
        String resolveUserDesc = ctx.classMap.containsKey(ClassNames.TL_CONTACTS_RESOLVE_USERNAME)
                ? found.get(ClassNames.TL_CONTACTS_RESOLVE_USERNAME) : null;
        if (resolveUserDesc != null) {
            String userField = MappingContext.hasFieldNamed(scanner, resolveUserDesc, "username")
                    ? "username"
                    : findNthReadFieldInSerialize(scanner, resolveUserDesc, resolveUserDesc, "Ljava/lang/String;", 0);
            if (userField != null) {
                ctx.addField("TL_contacts_resolveUsername", "username", userField);
            }
        }
        String resolvedPeerDesc = ctx.classMap.containsKey(ClassNames.TL_CONTACTS_RESOLVED_PEER)
                ? found.get(ClassNames.TL_CONTACTS_RESOLVED_PEER) : null;
        if (resolvedPeerDesc != null) {
            String chatsField = MappingContext.hasFieldNamed(scanner, resolvedPeerDesc, "chats")
                    ? "chats"
                    : findNthReadFieldInSerialize(scanner, resolvedPeerDesc, resolvedPeerDesc, "Ljava/util/ArrayList;", 0);
            if (chatsField != null) {
                ctx.addField("TL_contacts_resolvedPeer", "chats", chatsField);
            }
        }
        String getHistoryDesc = ctx.classMap.containsKey(ClassNames.TL_MESSAGES_GET_HISTORY)
                ? found.get(ClassNames.TL_MESSAGES_GET_HISTORY) : null;
        if (getHistoryDesc != null) {
            if (inputPeerDesc != null) {
                String peerField = MappingContext.hasFieldNamed(scanner, getHistoryDesc, "peer")
                        ? "peer"
                        : scanner.findSingleField(getHistoryDesc, false, inputPeerDesc);
                if (peerField != null) {
                    ctx.addField("TL_messages_getHistory", "peer", peerField);
                }
            }
            String limitField = MappingContext.hasFieldNamed(scanner, getHistoryDesc, "limit")
                    ? "limit"
                    : findNthReadFieldInSerialize(scanner, getHistoryDesc, getHistoryDesc, "I", 3);
            if (limitField != null) {
                ctx.addField("TL_messages_getHistory", "limit", limitField);
            }
        }
        String inputChannelDesc = ctx.classMap.containsKey(ClassNames.TL_INPUT_CHANNEL)
                ? found.get(ClassNames.TL_INPUT_CHANNEL) : null;
        String inputChannelBaseDesc = findTlBaseClass(scanner, inputChannelDesc, tlObjectDesc);
        if (inputChannelDesc != null && inputChannelBaseDesc != null) {
            ctx.addClass("org.telegram.tgnet.TLRPC$InputChannel", inputChannelBaseDesc);
            String cidField = MappingContext.hasFieldNamed(scanner, inputChannelBaseDesc, "channel_id")
                    ? "channel_id"
                    : findNthReadFieldInSerialize(scanner, inputChannelDesc, inputChannelBaseDesc, "J", 0);
            if (cidField != null) {
                ctx.addField("TLRPC$InputChannel", "channel_id", cidField);
            }
            String ahField = MappingContext.hasFieldNamed(scanner, inputChannelBaseDesc, "access_hash")
                    ? "access_hash"
                    : findNthReadFieldInSerialize(scanner, inputChannelDesc, inputChannelBaseDesc, "J", 1);
            if (ahField != null) {
                ctx.addField("TLRPC$InputChannel", "access_hash", ahField);
            }
        }
        String joinChannelDesc = ctx.classMap.containsKey(ClassNames.TL_CHANNELS_JOIN_CHANNEL)
                ? found.get(ClassNames.TL_CHANNELS_JOIN_CHANNEL) : null;
        if (joinChannelDesc != null && inputChannelBaseDesc != null) {
            String chField = MappingContext.hasFieldNamed(scanner, joinChannelDesc, "channel")
                    ? "channel"
                    : scanner.findSingleField(joinChannelDesc, false, inputChannelBaseDesc);
            if (chField != null) {
                ctx.addField("TL_channels_joinChannel", "channel", chField);
            }
        }

        String delMsgDesc = ctx.classMap.containsKey(ClassNames.TL_UPDATE_DELETE_MESSAGES)
                ? found.get(ClassNames.TL_UPDATE_DELETE_MESSAGES) : null;
        if (delMsgDesc != null) {
            ctx.addField("TL_update$TL_updateDeleteMessages", "messages",
                    scanner.findSingleField(delMsgDesc, false, "Ljava/util/ArrayList;"));
        }
        String delChDesc = ctx.classMap.containsKey(ClassNames.TL_UPDATE_DELETE_CHANNEL_MESSAGES)
                ? found.get(ClassNames.TL_UPDATE_DELETE_CHANNEL_MESSAGES) : null;
        if (delChDesc != null) {
            ctx.addField("TL_update$TL_updateDeleteChannelMessages", "channel_id",
                    scanner.findSingleField(delChDesc, false, "J"));
            ctx.addField("TL_update$TL_updateDeleteChannelMessages", "messages",
                    scanner.findSingleField(delChDesc, false, "Ljava/util/ArrayList;"));
        }
        String statusDesc = ctx.classMap.containsKey(ClassNames.TL_ACCOUNT_UPDATE_STATUS)
                ? found.get(ClassNames.TL_ACCOUNT_UPDATE_STATUS) : null;
        if (statusDesc != null) {
            ctx.addField("TL_account$updateStatus", "offline",
                    scanner.findSingleField(statusDesc, false, "Z"));
        }
        String readHistDesc = ctx.classMap.containsKey(ClassNames.TL_MESSAGES_READ_HISTORY)
                ? found.get(ClassNames.TL_MESSAGES_READ_HISTORY) : null;
        if (readHistDesc != null) {
            ctx.addField("TLRPC$TL_messages_readHistory", "max_id",
                    scanner.findSingleField(readHistDesc, false, "I"));
            for (DexScanner.FieldInfo f : scanner.getFields(readHistDesc)) {
                if (!f.isStatic && f.typeDesc.startsWith("L")
                        && !f.typeDesc.startsWith("Ljava/") && !f.typeDesc.startsWith("Landroid/")) {
                    ctx.addField("TLRPC$TL_messages_readHistory", "peer", f.name);
                    if (!ctx.classMap.containsKey("org.telegram.tgnet.TLRPC$InputPeer")) {
                        ctx.addClass("org.telegram.tgnet.TLRPC$InputPeer", f.typeDesc);
                    }
                    break;
                }
            }
        }
        String chReadHistDesc = ctx.classMap.containsKey(ClassNames.TL_CHANNELS_READ_HISTORY)
                ? found.get(ClassNames.TL_CHANNELS_READ_HISTORY) : null;
        if (chReadHistDesc != null) {
            ctx.addField("TLRPC$TL_channels_readHistory", "max_id",
                    scanner.findSingleField(chReadHistDesc, false, "I"));
            for (DexScanner.FieldInfo f : scanner.getFields(chReadHistDesc)) {
                if (!f.isStatic && f.typeDesc.startsWith("L")
                        && !f.typeDesc.startsWith("Ljava/") && !f.typeDesc.startsWith("Landroid/")) {
                    ctx.addField("TLRPC$TL_channels_readHistory", "channel", f.name);
                    break;
                }
            }
        }
        if (ctx.classMap.containsKey(ClassNames.TL_MESSAGES_READ_DISCUSSION)) {
            resolveReadPeerField(ctx, scanner, found.get(ClassNames.TL_MESSAGES_READ_DISCUSSION), "TLRPC$TL_messages_readDiscussion");
        }
        if (ctx.classMap.containsKey(ClassNames.TL_MESSAGES_READ_MENTIONS)) {
            resolveReadPeerField(ctx, scanner, found.get(ClassNames.TL_MESSAGES_READ_MENTIONS), "TLRPC$TL_messages_readMentions");
        }
        if (ctx.classMap.containsKey(ClassNames.TL_MESSAGES_READ_REACTIONS)) {
            resolveReadPeerField(ctx, scanner, found.get(ClassNames.TL_MESSAGES_READ_REACTIONS), "TLRPC$TL_messages_readReactions");
        }
        if (ctx.classMap.containsKey(ClassNames.TL_MESSAGES_READ_POLL_VOTES)) {
            resolveReadPeerField(ctx, scanner, found.get(ClassNames.TL_MESSAGES_READ_POLL_VOTES), "TLRPC$TL_messages_readPollVotes");
        }
        if (ctx.classMap.containsKey(ClassNames.TL_MESSAGES_READ_SAVED_HISTORY)) {
            resolveReadSavedHistoryPeers(ctx, scanner, found.get(ClassNames.TL_MESSAGES_READ_SAVED_HISTORY), 0xba4a3b5b);
        }
        String affectedDesc = ctx.classMap.containsKey(ClassNames.TL_MESSAGES_AFFECTED)
                ? found.get(ClassNames.TL_MESSAGES_AFFECTED) : null;
        if (affectedDesc != null) {
            List<String> intFields = new ArrayList<>();
            for (DexScanner.FieldInfo f : scanner.getFields(affectedDesc)) {
                if (!f.isStatic && "I".equals(f.typeDesc)) {
                    intFields.add(f.name);
                }
            }
            if (intFields.size() >= 2) {
                ctx.addField("TLRPC$TL_messages_affectedMessages", "pts", intFields.get(0));
                ctx.addField("TLRPC$TL_messages_affectedMessages", "pts_count", intFields.get(1));
            }
        }
        String affectedHistDesc = ctx.classMap.containsKey(ClassNames.TL_MESSAGES_AFFECTED_HISTORY)
                ? found.get(ClassNames.TL_MESSAGES_AFFECTED_HISTORY) : null;
        if (affectedHistDesc != null) {
            if (!MappingContext.hasFieldNamed(scanner, affectedHistDesc, "pts")) {
                List<String> intFields = new ArrayList<>();
                for (DexScanner.FieldInfo f : scanner.getFields(affectedHistDesc)) {
                    if (!f.isStatic && "I".equals(f.typeDesc)) {
                        intFields.add(f.name);
                    }
                }
                if (intFields.size() >= 3) {
                    ctx.addField("TLRPC$TL_messages_affectedHistory", "pts", intFields.get(0));
                    ctx.addField("TLRPC$TL_messages_affectedHistory", "pts_count", intFields.get(1));
                    ctx.addField("TLRPC$TL_messages_affectedHistory", "offset", intFields.get(2));
                }
            }
        }

        String tlEditDesc = ctx.classMap.containsKey("org.telegram.tgnet.TLRPC$TL_messages_editMessage")
                ? DexScanner.javaToDesc(ctx.classMap.get("org.telegram.tgnet.TLRPC$TL_messages_editMessage"))
                : "Lorg/telegram/tgnet/TLRPC$TL_messages_editMessage;";
        if (MappingContext.hasClass(scanner, tlEditDesc)) {
            if (!MappingContext.hasFieldNamed(scanner, tlEditDesc, "message")) {
                String msgStr = scanner.findSingleField(tlEditDesc, false, "Ljava/lang/String;");
                if (msgStr != null) ctx.addField("TLRPC$TL_messages_editMessage", "message", msgStr);
            }
            if (!MappingContext.hasFieldNamed(scanner, tlEditDesc, "peer") || !MappingContext.hasFieldNamed(scanner, tlEditDesc, "id")) {
                String resolvedInputPeerDesc = ctx.resolvedDescOrRaw("org.telegram.tgnet.TLRPC$InputPeer");
                for (DexScanner.MethodInfo m : scanner.getMethods(tlEditDesc)) {
                    if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1 && m.getInsnsSize() > 80) {
                        boolean seenPeer = false;
                        String peerFld = null;
                        String idFld = null;
                        for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(tlEditDesc, m.name, m.paramDescs, tlEditDesc)) {
                            if (!seenPeer && resolvedInputPeerDesc.equals(rf.typeDesc)) {
                                seenPeer = true;
                                peerFld = rf.name;
                            } else if (seenPeer && idFld == null && "I".equals(rf.typeDesc)) {
                                idFld = rf.name;
                                break;
                            }
                        }
                        if (peerFld != null) ctx.addField("TLRPC$TL_messages_editMessage", "peer", peerFld);
                        if (idFld != null) ctx.addField("TLRPC$TL_messages_editMessage", "id", idFld);
                        break;
                    }
                }
            }
        }

        String msgDescResolved = ctx.resolvedDescOrRaw(ClassNames.MESSAGE);
        String editMsgUpdDesc = ctx.classMap.containsKey(ClassNames.TL_UPDATE_EDIT_MESSAGE)
                ? found.get(ClassNames.TL_UPDATE_EDIT_MESSAGE) : null;
        if (editMsgUpdDesc != null) {
            ctx.addField("TL_update$TL_updateEditMessage", "message",
                    scanner.findSingleField(editMsgUpdDesc, false, msgDescResolved));
        }
        String editChUpdDesc = ctx.classMap.containsKey(ClassNames.TL_UPDATE_EDIT_CHANNEL_MESSAGE)
                ? found.get(ClassNames.TL_UPDATE_EDIT_CHANNEL_MESSAGE) : null;
        if (editChUpdDesc != null) {
            ctx.addField("TL_update$TL_updateEditChannelMessage", "message",
                    scanner.findSingleField(editChUpdDesc, false, msgDescResolved));
        }

        String resolvedInputPeerForSend = ctx.resolvedDescOrRaw("org.telegram.tgnet.TLRPC$InputPeer");
        String[][] sendPeerTargets = {
                {ClassNames.TL_MESSAGES_SEND_MESSAGE, "TLRPC$TL_messages_sendMessage"},
                {ClassNames.TL_MESSAGES_SEND_MEDIA, "TLRPC$TL_messages_sendMedia"},
                {ClassNames.TL_MESSAGES_SEND_REACTION, "TLRPC$TL_messages_sendReaction"},
                {ClassNames.TL_MESSAGES_SEND_PAID_REACTION, "TLRPC$TL_messages_sendPaidReaction"},
                {ClassNames.TL_MESSAGES_SEND_MULTI_MEDIA, "TLRPC$TL_messages_sendMultiMedia"}
        };
        for (String[] pair : sendPeerTargets) {
            if (!ctx.classMap.containsKey(pair[0])) continue;
            String sendDesc = found.get(pair[0]);
            if (sendDesc == null || MappingContext.hasFieldNamed(scanner, sendDesc, "peer")) continue;
            for (DexScanner.FieldInfo f : scanner.getFields(sendDesc)) {
                if (!f.isStatic && resolvedInputPeerForSend.equals(f.typeDesc)) {
                    ctx.addField(pair[1], "peer", f.name);
                    break;
                }
            }
        }
        // Resolve TLRPC$Dialog and TLRPC$Document base classes from concrete TL subtypes
        String dialogSubDesc = found.get(TL_DIALOG_KEY);
        String dialogBase = findTlBaseClass(scanner, dialogSubDesc, tlObjectDesc);
        if (dialogBase != null) {
            ctx.addClass("org.telegram.tgnet.TLRPC$Dialog", dialogBase);
            if (peerDesc != null && !MappingContext.hasFieldNamed(scanner, dialogBase, "peer")) {
                String dialogPeer = scanner.findSingleField(dialogBase, false, peerDesc);
                if (dialogPeer != null) {
                    ctx.addField("TLRPC$Dialog", "peer", dialogPeer);
                }
            }
            resolveDialogSyncFields(ctx, scanner, dialogSubDesc, dialogBase, targetMatchedCtor.get(TL_DIALOG_KEY));
        }
        resolveDialogSyncContainersAndUpdates(
                ctx, scanner, tlObjectDesc, found, peerDesc,
                resolvedInputPeerForSend, inputChannelBaseDesc, dialogBase,
                TL_MESSAGES_DIALOGS_KEY, TL_CHANNEL_FULL_KEY);
        String tlDocSubDesc = found.get(ClassNames.TLRPC_TL_DOCUMENT);
        String docBase = findTlBaseClass(scanner, tlDocSubDesc, tlObjectDesc);
        if (docBase != null) {
            ctx.addClass(ClassNames.TLRPC_DOCUMENT, docBase);
        }

        String userFullSubDesc = found.get(TL_USER_FULL_134_KEY);
        if (userFullSubDesc == null) userFullSubDesc = found.get(TL_USER_FULL_132_KEY);
        if (userFullSubDesc == null) userFullSubDesc = found.get(TL_USER_FULL_OLD_KEY);
        String replyHeaderSubDesc = found.get(TL_REPLY_HEADER_NEW_KEY);
        if (replyHeaderSubDesc == null) replyHeaderSubDesc = found.get(TL_REPLY_HEADER_OLD_KEY);
        resolveCopyForwardTlFields(
                ctx, scanner, tlObjectDesc, found,
                userFullSubDesc, found.get(TL_PHOTO_KEY), tlDocSubDesc, docBase,
                replyHeaderSubDesc, found.get(TL_INPUT_USER_KEY));

        resolveObfuscatedMediaFields(ctx, scanner, tlObjectDesc);

        return found.get(ClassNames.TL_MESSAGES_GET_SPONSORED_MESSAGES);
    }

    private static void resolveCopyForwardTlFields(
            MappingContext ctx,
            DexScanner scanner,
            String tlObjectDesc,
            Map<String, String> found,
            String userFullSubDesc,
            String photoSubDesc,
            String tlDocSubDesc,
            String docBase,
            String replyHeaderSubDesc,
            String inputUserSubDesc) {
        // 1. TLRPC$UserFull + noforwards_my_enabled / noforwards_peer_enabled
        String userFullBase = findTlBaseClass(scanner, userFullSubDesc, tlObjectDesc);
        if (userFullBase != null) {
            ctx.addClass(ClassNames.TLRPC_USER_FULL, userFullBase);
            if (!MappingContext.hasFieldNamed(scanner, userFullBase, "noforwards_peer_enabled")) {
                resolveUserFullNoForwardsFields(ctx, scanner, userFullSubDesc, userFullBase);
            }
        }

        // 2. TLRPC$Photo (id, access_hash, sizes)
        String photoBase = findTlBaseClass(scanner, photoSubDesc, tlObjectDesc);
        if (photoBase != null) {
            ctx.addClass(ClassNames.TLRPC_PHOTO, photoBase);
            if (!MappingContext.hasFieldNamed(scanner, photoBase, "sizes")) {
                List<String> longs = collectDistinctReadFieldsInSerialize(scanner, photoSubDesc, photoBase, "J");
                if (longs.size() >= 2) {
                    ctx.addField("TLRPC$Photo", "id", longs.get(0));
                    ctx.addField("TLRPC$Photo", "access_hash", longs.get(1));
                }
                List<String> lists = collectDistinctReadFieldsInSerialize(scanner, photoSubDesc, photoBase, "Ljava/util/ArrayList;");
                if (!lists.isEmpty()) {
                    ctx.addField("TLRPC$Photo", "sizes", lists.get(0));
                }
            }
        }

        // 3. TLRPC$PhotoSize (w, h, size) & TL_photoSizeProgressive (sizes)
        String tlPhotoSizeDesc = found.get(ClassNames.TLRPC_TL_PHOTO_SIZE);
        String photoSizeBase = findTlBaseClass(scanner, tlPhotoSizeDesc, tlObjectDesc);
        if (photoSizeBase != null) {
            ctx.addClass(ClassNames.TLRPC_PHOTO_SIZE, photoSizeBase);
            if (!MappingContext.hasFieldNamed(scanner, photoSizeBase, "size")) {
                List<String> ints = collectDistinctReadFieldsInSerialize(scanner, tlPhotoSizeDesc, photoSizeBase, "I");
                if (ints.size() >= 3) {
                    ctx.addField("TLRPC$PhotoSize", "w", ints.get(0));
                    ctx.addField("TLRPC$PhotoSize", "h", ints.get(1));
                    ctx.addField("TLRPC$PhotoSize", "size", ints.get(2));
                }
            }
        }
        String progDesc = found.get(ClassNames.TLRPC_TL_PHOTO_SIZE_PROGRESSIVE);
        if (progDesc != null && !MappingContext.hasFieldNamed(scanner, progDesc, "sizes")) {
            String progSizes = scanner.findSingleField(progDesc, false, "Ljava/util/ArrayList;");
            if (progSizes != null) {
                ctx.addField("TLRPC$TL_photoSizeProgressive", "sizes", progSizes);
            }
        }

        // 4. TLRPC$Document (id, access_hash, size)
        if (docBase != null && tlDocSubDesc != null && !MappingContext.hasFieldNamed(scanner, docBase, "size")) {
            List<String> longs = collectDistinctReadFieldsInSerialize(scanner, tlDocSubDesc, docBase, "J");
            if (longs.size() >= 3) {
                ctx.addField("TLRPC$Document", "id", longs.get(0));
                ctx.addField("TLRPC$Document", "access_hash", longs.get(1));
                ctx.addField("TLRPC$Document", "size", longs.get(2));
            }
        }

        // 5. TLRPC$TL_username (active, username)
        String usernameDesc = found.get(ClassNames.TLRPC_TL_USERNAME);
        if (usernameDesc != null && !MappingContext.hasFieldNamed(scanner, usernameDesc, "username")) {
            String uStr = scanner.findSingleField(usernameDesc, false, "Ljava/lang/String;");
            if (uStr != null) {
                ctx.addField("TLRPC$TL_username", "username", uStr);
            }
            List<String> bools = collectDistinctReadFieldsInSerialize(scanner, usernameDesc, usernameDesc, "Z");
            if (bools.size() >= 2) {
                ctx.addField("TLRPC$TL_username", "active", bools.get(1));
            }
        }

        // 6. TLRPC$MessageReplyHeader (forum_topic, reply_to_msg_id, reply_to_top_id) + TLRPC$Message#reply_to
        String replyHeaderBase = findTlBaseClass(scanner, replyHeaderSubDesc, tlObjectDesc);
        if (replyHeaderBase == null && replyHeaderSubDesc != null) {
            replyHeaderBase = replyHeaderSubDesc;
        }
        if (replyHeaderBase != null) {
            ctx.addClass(ClassNames.TLRPC_MESSAGE_REPLY_HEADER, replyHeaderBase);
            String msgDescResolved = ctx.resolvedDescOrRaw(ClassNames.MESSAGE);
            if (msgDescResolved != null && !MappingContext.hasFieldNamed(scanner, msgDescResolved, "reply_to")) {
                String replyToField = scanner.findSingleField(msgDescResolved, false, replyHeaderBase);
                if (replyToField != null) {
                    ctx.addField("TLRPC$Message", "reply_to", replyToField);
                }
            }
            if (!MappingContext.hasFieldNamed(scanner, replyHeaderBase, "reply_to_msg_id")) {
                for (DexScanner.MethodInfo m : scanner.getMethods(replyHeaderSubDesc)) {
                    if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 2
                            && "Z".equals(m.paramDescs[1]) && m.getInsnsSize() > 30) {
                        List<String> bools = new ArrayList<>();
                        List<String> ints = new ArrayList<>();
                        for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                                replyHeaderSubDesc, m.name, m.paramDescs, replyHeaderBase)) {
                            if ("Z".equals(wf.typeDesc) && !bools.contains(wf.name)) {
                                bools.add(wf.name);
                            } else if ("I".equals(wf.typeDesc) && !ints.contains(wf.name)) {
                                ints.add(wf.name);
                            }
                        }
                        if (bools.size() >= 2) {
                            ctx.addField("TLRPC$MessageReplyHeader", "forum_topic", bools.get(1));
                        }
                        if (ints.size() >= 3) {
                            ctx.addField("TLRPC$MessageReplyHeader", "reply_to_msg_id", ints.get(1));
                            ctx.addField("TLRPC$MessageReplyHeader", "reply_to_top_id", ints.get(2));
                        }
                        break;
                    }
                }
            }
        }

        // 7. TLRPC$InputUser (user_id, access_hash)
        String inputUserSelfDesc = found.get(ClassNames.TLRPC_TL_INPUT_USER_SELF);
        String inputUserBase = findTlBaseClass(scanner, inputUserSelfDesc, tlObjectDesc);
        if (inputUserBase == null) {
            inputUserBase = findTlBaseClass(scanner, inputUserSubDesc, tlObjectDesc);
        }
        if (inputUserBase != null) {
            ctx.addClass(ClassNames.TLRPC_INPUT_USER, inputUserBase);
            if (!MappingContext.hasFieldNamed(scanner, inputUserBase, "access_hash") && inputUserSubDesc != null) {
                List<String> longs = collectDistinctReadFieldsInSerialize(scanner, inputUserSubDesc, inputUserBase, "J");
                if (longs.size() >= 2) {
                    ctx.addField("TLRPC$InputUser", "user_id", longs.get(0));
                    ctx.addField("TLRPC$InputUser", "access_hash", longs.get(1));
                }
            }
        }

        // 8. TLRPC$MessageEntity (offset, length, url) & TL_inputMessageEntityMentionName (user_id)
        String entityBoldDesc = found.get(ClassNames.TLRPC_TL_MESSAGE_ENTITY_BOLD);
        String entityTextUrlDesc = found.get(ClassNames.TLRPC_TL_MESSAGE_ENTITY_TEXT_URL);
        String entityMentionDesc = found.get(ClassNames.TLRPC_TL_INPUT_MESSAGE_ENTITY_MENTION_NAME);
        String entityBase = findTlBaseClass(scanner, entityBoldDesc, tlObjectDesc);
        if (entityBase == null) entityBase = findTlBaseClass(scanner, entityTextUrlDesc, tlObjectDesc);
        if (entityBase != null) {
            ctx.addClass(ClassNames.TLRPC_MESSAGE_ENTITY, entityBase);
            if (!MappingContext.hasFieldNamed(scanner, entityBase, "offset")) {
                String probe = entityBoldDesc != null ? entityBoldDesc : entityTextUrlDesc;
                List<String> ints = collectDistinctReadFieldsInSerialize(scanner, probe, entityBase, "I");
                if (ints.size() >= 2) {
                    ctx.addField("TLRPC$MessageEntity", "offset", ints.get(0));
                    ctx.addField("TLRPC$MessageEntity", "length", ints.get(1));
                }
            }
            if (!MappingContext.hasFieldNamed(scanner, entityBase, "url") && entityTextUrlDesc != null) {
                List<String> strs = collectDistinctReadFieldsInSerialize(
                        scanner, entityTextUrlDesc, entityBase, "Ljava/lang/String;");
                if (!strs.isEmpty()) {
                    ctx.addField("TLRPC$MessageEntity", "url", strs.get(0));
                }
            }
        }
        if (entityMentionDesc != null && inputUserBase != null
                && !MappingContext.hasFieldNamed(scanner, entityMentionDesc, "user_id")) {
            String uidField = scanner.findSingleField(entityMentionDesc, false, inputUserBase);
            if (uidField != null) {
                ctx.addField("TLRPC$TL_inputMessageEntityMentionName", "user_id", uidField);
            }
        }

        // 9. TLRPC$DocumentAttribute (round_message, voice)
        String attrVideoDesc = found.get(ClassNames.TLRPC_TL_DOCUMENT_ATTRIBUTE_VIDEO);
        String attrAudioDesc = found.get(ClassNames.TLRPC_TL_DOCUMENT_ATTRIBUTE_AUDIO);
        String attrBase = findTlBaseClass(scanner, attrVideoDesc, tlObjectDesc);
        if (attrBase == null) attrBase = findTlBaseClass(scanner, attrAudioDesc, tlObjectDesc);
        if (attrBase != null) {
            if (!MappingContext.hasFieldNamed(scanner, attrBase, "round_message") && attrVideoDesc != null) {
                List<String> vBools = collectDistinctReadFieldsInSerialize(scanner, attrVideoDesc, attrBase, "Z");
                if (!vBools.isEmpty()) {
                    ctx.addField("TLRPC$DocumentAttribute", "round_message", vBools.get(0));
                }
            }
            if (!MappingContext.hasFieldNamed(scanner, attrBase, "voice") && attrAudioDesc != null) {
                List<String> aBools = collectDistinctReadFieldsInSerialize(scanner, attrAudioDesc, attrBase, "Z");
                if (!aBools.isEmpty()) {
                    ctx.addField("TLRPC$DocumentAttribute", "voice", aBools.get(0));
                }
            }
        }
    }

    private static void resolveUserFullNoForwardsFields(
            MappingContext ctx, DexScanner scanner, String userFullSubDesc, String userFullBase) {
        if (userFullSubDesc == null || userFullBase == null) return;
        for (DexScanner.MethodInfo m : scanner.getMethods(userFullSubDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 2
                    || !"Z".equals(m.paramDescs[1]) || m.getInsnsSize() < 150) {
                continue;
            }
            int intWritesSeen = 0;
            String firstIntName = null;
            List<String> boolsAfterFlags2 = new ArrayList<>();
            for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                    userFullSubDesc, m.name, m.paramDescs, userFullBase)) {
                if ("I".equals(wf.typeDesc)) {
                    if (firstIntName == null) {
                        firstIntName = wf.name;
                        intWritesSeen = 1;
                    } else if (!wf.name.equals(firstIntName) && intWritesSeen == 1) {
                        intWritesSeen = 2;
                    }
                } else if (intWritesSeen == 2 && "Z".equals(wf.typeDesc)
                        && !boolsAfterFlags2.contains(wf.name)) {
                    boolsAfterFlags2.add(wf.name);
                } else if (intWritesSeen == 2 && "J".equals(wf.typeDesc)) {
                    // id:J marks the end of the flags2 boolean block
                    break;
                }
            }
            // flags2 booleans in MTProto TL_userFull wire order:
            // [0]=sponsored_enabled, [1]=can_view_revenue, [2]=bot_can_manage_emoji_status,
            // [3]=display_gifts_button, [4]=noforwards_my_enabled, [5]=noforwards_peer_enabled
            if (boolsAfterFlags2.size() >= 6) {
                ctx.addField("TLRPC$UserFull", "noforwards_my_enabled", boolsAfterFlags2.get(4));
                ctx.addField("TLRPC$UserFull", "noforwards_peer_enabled", boolsAfterFlags2.get(5));
                return;
            }
        }
    }

    private static void resolveDialogSyncFields(
            MappingContext ctx,
            DexScanner scanner,
            String dialogSubDesc,
            String dialogBase,
            Integer matchedCtor) {
        if (dialogSubDesc == null || dialogBase == null) return;
        if (MappingContext.hasFieldNamed(scanner, dialogBase, "read_inbox_max_id")
                && MappingContext.hasFieldNamed(scanner, dialogBase, "unread_count")
                && MappingContext.hasFieldNamed(scanner, dialogBase, "top_message")) {
            return;
        }
        List<String> ints = collectDistinctReadFieldsInSerialize(scanner, dialogSubDesc, dialogBase, "I");
        // MTProto TL_dialog wire order:
        // [0]=flags, [1]=top_message, [2]=read_inbox_max_id, [3]=read_outbox_max_id,
        // [4]=unread_count, [5]=unread_mentions_count, [6]=unread_reactions_count,
        // [7]=unread_poll_votes_count (layer 223+, ctor 0xfc89f7f3)
        if (ints.size() >= 7) {
            ctx.addField("TLRPC$Dialog", "top_message", ints.get(1));
            ctx.addField("TLRPC$Dialog", "read_inbox_max_id", ints.get(2));
            ctx.addField("TLRPC$Dialog", "unread_count", ints.get(4));
            ctx.addField("TLRPC$Dialog", "unread_mentions_count", ints.get(5));
            ctx.addField("TLRPC$Dialog", "unread_reactions_count", ints.get(6));
            if (matchedCtor != null && matchedCtor == 0xfc89f7f3 && ints.size() >= 8) {
                ctx.addField("TLRPC$Dialog", "unread_poll_votes_count", ints.get(7));
            }
        }
    }

    private static void resolveDialogSyncContainersAndUpdates(
            MappingContext ctx,
            DexScanner scanner,
            String tlObjectDesc,
            Map<String, String> found,
            String peerDesc,
            String inputPeerDesc,
            String inputChannelBaseDesc,
            String dialogBase,
            String tlMessagesDialogsKey,
            String tlChannelFullKey) {
        // 1. TLRPC$messages_Dialogs (dialogs, messages)
        String dlgsSubDesc = found.get(tlMessagesDialogsKey);
        String dlgsBase = findTlBaseClass(scanner, dlgsSubDesc, tlObjectDesc);
        if (dlgsBase != null) {
            ctx.addClass(ClassNames.TL_MESSAGES_DIALOGS, dlgsBase);
            if (!MappingContext.hasFieldNamed(scanner, dlgsBase, "dialogs")
                    || !MappingContext.hasFieldNamed(scanner, dlgsBase, "messages")) {
                List<String> lists = collectDistinctReadFieldsInSerialize(
                        scanner, dlgsSubDesc, dlgsBase, "Ljava/util/ArrayList;");
                if (lists.size() >= 2) {
                    ctx.addField("TLRPC$messages_Dialogs", "dialogs", lists.get(0));
                    ctx.addField("TLRPC$messages_Dialogs", "messages", lists.get(1));
                }
            }
        }

        // 2. TLRPC$TL_messages_peerDialogs (dialogs, messages)
        String peerDlgsDesc = ctx.classMap.containsKey(ClassNames.TL_MESSAGES_PEER_DIALOGS)
                ? found.get(ClassNames.TL_MESSAGES_PEER_DIALOGS) : null;
        if (peerDlgsDesc != null && (!MappingContext.hasFieldNamed(scanner, peerDlgsDesc, "dialogs")
                || !MappingContext.hasFieldNamed(scanner, peerDlgsDesc, "messages"))) {
            List<String> lists = collectDistinctReadFieldsInSerialize(
                    scanner, peerDlgsDesc, peerDlgsDesc, "Ljava/util/ArrayList;");
            if (lists.size() >= 2) {
                ctx.addField("TLRPC$TL_messages_peerDialogs", "dialogs", lists.get(0));
                ctx.addField("TLRPC$TL_messages_peerDialogs", "messages", lists.get(1));
            }
        }

        // 3. TLRPC$updates_ChannelDifference (dialog, messages) from TL_updates_channelDifferenceTooLong
        String chDiffSubDesc = ctx.classMap.containsKey(ClassNames.TL_UPDATES_CHANNEL_DIFFERENCE_TOO_LONG)
                ? found.get(ClassNames.TL_UPDATES_CHANNEL_DIFFERENCE_TOO_LONG) : null;
        String chDiffBase = findTlBaseClass(scanner, chDiffSubDesc, tlObjectDesc);
        if (chDiffSubDesc != null && chDiffBase != null && dialogBase != null) {
            if (!MappingContext.hasFieldNamed(scanner, chDiffBase, "dialog")) {
                String dlgField = scanner.findSingleField(chDiffBase, false, dialogBase);
                if (dlgField != null) {
                    ctx.addField("TLRPC$updates_ChannelDifference", "dialog", dlgField);
                }
            }
            if (!MappingContext.hasFieldNamed(scanner, chDiffBase, "messages")) {
                String msgListField = findFirstFieldAfterTypeInSerialize(
                        scanner, chDiffSubDesc, chDiffBase, dialogBase, "Ljava/util/ArrayList;");
                if (msgListField != null) {
                    ctx.addField("TLRPC$updates_ChannelDifference", "messages", msgListField);
                }
            }
        }

        // 4. TLRPC$TL_messages_chatFull (full_chat) + TLRPC$ChatFull (id, read_inbox_max_id, unread_count)
        String chatFullWrapDesc = ctx.classMap.containsKey(ClassNames.TL_MESSAGES_CHAT_FULL)
                ? found.get(ClassNames.TL_MESSAGES_CHAT_FULL) : null;
        String chatFullBaseDesc = null;
        if (chatFullWrapDesc != null) {
            for (DexScanner.FieldInfo f : scanner.getFields(chatFullWrapDesc)) {
                if (!f.isStatic && f.typeDesc.startsWith("L")
                        && !"Ljava/util/ArrayList;".equals(f.typeDesc)
                        && !f.typeDesc.startsWith("Ljava/")) {
                    if (!MappingContext.hasFieldNamed(scanner, chatFullWrapDesc, "full_chat")) {
                        ctx.addField("TLRPC$TL_messages_chatFull", "full_chat", f.name);
                    }
                    chatFullBaseDesc = f.typeDesc;
                    break;
                }
            }
        }
        String channelFullSubDesc = found.get(tlChannelFullKey);
        if (chatFullBaseDesc == null && channelFullSubDesc != null) {
            chatFullBaseDesc = findTlBaseClass(scanner, channelFullSubDesc, tlObjectDesc);
        }
        if (chatFullBaseDesc != null
                && (!MappingContext.hasFieldNamed(scanner, chatFullBaseDesc, "read_inbox_max_id")
                || !MappingContext.hasFieldNamed(scanner, chatFullBaseDesc, "unread_count")
                || !MappingContext.hasFieldNamed(scanner, chatFullBaseDesc, "id"))) {
            resolveChannelFullReadFields(ctx, scanner, channelFullSubDesc, chatFullBaseDesc);
        }

        // 5. TL_updateReadHistoryInbox (peer, max_id, still_unread_count)
        String readHistUpdDesc = ctx.classMap.containsKey(ClassNames.TL_UPDATE_READ_HISTORY_INBOX)
                ? found.get(ClassNames.TL_UPDATE_READ_HISTORY_INBOX) : null;
        if (readHistUpdDesc != null) {
            if (peerDesc != null && !MappingContext.hasFieldNamed(scanner, readHistUpdDesc, "peer")) {
                String pf = scanner.findSingleField(readHistUpdDesc, false, peerDesc);
                if (pf != null) ctx.addField("TL_update$TL_updateReadHistoryInbox", "peer", pf);
            }
            if (!MappingContext.hasFieldNamed(scanner, readHistUpdDesc, "max_id")
                    || !MappingContext.hasFieldNamed(scanner, readHistUpdDesc, "still_unread_count")) {
                List<String> ints = collectDistinctReadFieldsInSerialize(
                        scanner, readHistUpdDesc, readHistUpdDesc, "I");
                // Tail of wire order is always: ..., max_id, still_unread_count, pts, pts_count
                int n = ints.size();
                if (n >= 4) {
                    ctx.addField("TL_update$TL_updateReadHistoryInbox", "max_id", ints.get(n - 4));
                    ctx.addField("TL_update$TL_updateReadHistoryInbox", "still_unread_count", ints.get(n - 3));
                }
            }
        }

        // 6. TL_updateReadChannelInbox (channel_id, max_id, still_unread_count)
        String readChUpdDesc = ctx.classMap.containsKey(ClassNames.TL_UPDATE_READ_CHANNEL_INBOX)
                ? found.get(ClassNames.TL_UPDATE_READ_CHANNEL_INBOX) : null;
        if (readChUpdDesc != null) {
            if (!MappingContext.hasFieldNamed(scanner, readChUpdDesc, "channel_id")) {
                String chIdF = scanner.findSingleField(readChUpdDesc, false, "J");
                if (chIdF != null) ctx.addField("TL_update$TL_updateReadChannelInbox", "channel_id", chIdF);
            }
            if (!MappingContext.hasFieldNamed(scanner, readChUpdDesc, "max_id")
                    || !MappingContext.hasFieldNamed(scanner, readChUpdDesc, "still_unread_count")) {
                List<String> ints = collectDistinctReadFieldsInSerialize(
                        scanner, readChUpdDesc, readChUpdDesc, "I");
                // Tail of wire order is always: ..., max_id, still_unread_count, pts
                int n = ints.size();
                if (n >= 3) {
                    ctx.addField("TL_update$TL_updateReadChannelInbox", "max_id", ints.get(n - 3));
                    ctx.addField("TL_update$TL_updateReadChannelInbox", "still_unread_count", ints.get(n - 2));
                }
            }
        }

        // 7. TL_messages_deleteHistory (peer) & TL_channels_leaveChannel (channel)
        String delHistDesc = ctx.classMap.containsKey(ClassNames.TL_MESSAGES_DELETE_HISTORY)
                ? found.get(ClassNames.TL_MESSAGES_DELETE_HISTORY) : null;
        if (delHistDesc != null && inputPeerDesc != null
                && !MappingContext.hasFieldNamed(scanner, delHistDesc, "peer")) {
            String pf = scanner.findSingleField(delHistDesc, false, inputPeerDesc);
            if (pf != null) ctx.addField("TLRPC$TL_messages_deleteHistory", "peer", pf);
        }
        String leaveChDesc = ctx.classMap.containsKey(ClassNames.TL_CHANNELS_LEAVE_CHANNEL)
                ? found.get(ClassNames.TL_CHANNELS_LEAVE_CHANNEL) : null;
        if (leaveChDesc != null && inputChannelBaseDesc != null
                && !MappingContext.hasFieldNamed(scanner, leaveChDesc, "channel")) {
            String cf = scanner.findSingleField(leaveChDesc, false, inputChannelBaseDesc);
            if (cf != null) ctx.addField("TLRPC$TL_channels_leaveChannel", "channel", cf);
        }
    }

    private static void resolveChannelFullReadFields(
            MappingContext ctx, DexScanner scanner, String channelFullSubDesc, String chatFullBaseDesc) {
        if (channelFullSubDesc == null) {
            // Fallback: locate the largest TL_channelFull subclass under ChatFull if constructor changed
            final String[] best = new String[1];
            final int[] bestInsns = {0};
            scanner.findClassByPredicate(null, chatFullBaseDesc, (desc, fields, methods) -> {
                for (DexScanner.MethodInfo m : methods) {
                    if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1
                            && m.getInsnsSize() > bestInsns[0]) {
                        bestInsns[0] = m.getInsnsSize();
                        best[0] = desc;
                    }
                }
                return false;
            });
            channelFullSubDesc = best[0];
        }
        if (channelFullSubDesc == null) return;
        DexScanner.MethodInfo ser = findSerializeMethod(scanner, channelFullSubDesc);
        if (ser == null) return;
        List<DexScanner.FieldInfo> reads = scanner.getReadInstanceFieldsInMethod(
                channelFullSubDesc, ser.name, ser.paramDescs, chatFullBaseDesc);
        String flagsField = null;
        String idField = null;
        boolean seenAbout = false;
        List<String> consecutiveInts = new ArrayList<>();
        for (DexScanner.FieldInfo f : reads) {
            if (flagsField == null && "I".equals(f.typeDesc)) {
                flagsField = f.name;
            }
            if (idField == null && "J".equals(f.typeDesc)) {
                idField = f.name;
            }
            if (!seenAbout && "Ljava/lang/String;".equals(f.typeDesc)) {
                seenAbout = true;
                consecutiveInts.clear();
                continue;
            }
            if (seenAbout) {
                if ("I".equals(f.typeDesc) && !f.name.equals(flagsField)) {
                    consecutiveInts.add(f.name);
                } else {
                    if (consecutiveInts.size() >= 3) {
                        int sz = consecutiveInts.size();
                        if (idField != null) ctx.addField("TLRPC$ChatFull", "id", idField);
                        ctx.addField("TLRPC$ChatFull", "read_inbox_max_id", consecutiveInts.get(sz - 3));
                        ctx.addField("TLRPC$ChatFull", "unread_count", consecutiveInts.get(sz - 1));
                        return;
                    }
                    consecutiveInts.clear();
                }
            }
        }
        if (consecutiveInts.size() >= 3) {
            int sz = consecutiveInts.size();
            if (idField != null) ctx.addField("TLRPC$ChatFull", "id", idField);
            ctx.addField("TLRPC$ChatFull", "read_inbox_max_id", consecutiveInts.get(sz - 3));
            ctx.addField("TLRPC$ChatFull", "unread_count", consecutiveInts.get(sz - 1));
            return;
        }
        if (idField != null) {
            ctx.addField("TLRPC$ChatFull", "id", idField);
        }
    }

    private static DexScanner.MethodInfo findSerializeMethod(DexScanner scanner, String classDesc) {
        DexScanner.MethodInfo fallback = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(classDesc)) {
            if (m.codeOff == 0 || m.isStatic || !"V".equals(m.returnDesc)
                    || m.paramDescs.length != 1 || m.name.startsWith("<")) {
                continue;
            }
            if ("serializeToStream".equals(m.name)) {
                return m;
            }
            if (fallback == null || m.getInsnsSize() > fallback.getInsnsSize()) {
                fallback = m;
            }
        }
        return fallback;
    }

    private static List<String> collectDistinctReadFieldsInSerialize(
            DexScanner scanner, String subDesc, String ownerDesc, String targetTypeDesc) {
        List<String> out = new ArrayList<>();
        if (subDesc == null || ownerDesc == null) return out;
        DexScanner.MethodInfo ser = findSerializeMethod(scanner, subDesc);
        if (ser == null) return out;
        for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                subDesc, ser.name, ser.paramDescs, ownerDesc)) {
            if (targetTypeDesc.equals(rf.typeDesc) && !out.contains(rf.name)) {
                out.add(rf.name);
            }
        }
        return out;
    }

    private static String findFirstFieldAfterTypeInSerialize(
            DexScanner scanner, String subDesc, String ownerDesc, String anchorTypeDesc, String targetTypeDesc) {
        if (subDesc == null || ownerDesc == null) return null;
        DexScanner.MethodInfo ser = findSerializeMethod(scanner, subDesc);
        if (ser == null) return null;
        boolean seenAnchor = false;
        for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                subDesc, ser.name, ser.paramDescs, ownerDesc)) {
            if (!seenAnchor && anchorTypeDesc.equals(rf.typeDesc)) {
                seenAnchor = true;
            } else if (seenAnchor && targetTypeDesc.equals(rf.typeDesc)) {
                return rf.name;
            }
        }
        return null;
    }

    private static void resolveObfuscatedMediaFields(MappingContext ctx, DexScanner scanner, String tlObjectDesc) {
        if (tlObjectDesc == null) return;
        String mediaCls = ctx.classMap.get("org.telegram.tgnet.TLRPC$MessageMedia");
        String docCls = ctx.classMap.get("org.telegram.tgnet.TLRPC$Document");
        String mediaDesc = mediaCls != null ? DexScanner.javaToDesc(mediaCls) : null;
        String docDesc = docCls != null ? DexScanner.javaToDesc(docCls) : null;
        String peerCls = ctx.classMap.get("org.telegram.tgnet.TLRPC$Peer");
        String peerDesc = peerCls != null ? DexScanner.javaToDesc(peerCls) : null;

        // 1. TLRPC$Document#mime_type (unique String write in readParams) and #attributes (last ArrayList in serializeToStream)
        if (docDesc != null && !MappingContext.hasFieldNamed(scanner, docDesc, "mime_type")) {
            final String docDescFinal = docDesc;
            scanner.findClassByPredicate(null, docDescFinal, (desc, fields, methods) -> {
                boolean gotMime = ctx.fieldMap.containsKey("TLRPC$Document#mime_type");
                boolean gotAttrs = ctx.fieldMap.containsKey("TLRPC$Document#attributes");
                for (DexScanner.MethodInfo m : methods) {
                    if (!gotMime && !m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 2
                            && "Z".equals(m.paramDescs[1]) && m.getInsnsSize() > 50) {
                        List<String> strs = new ArrayList<>();
                        for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(desc, m.name, m.paramDescs, docDescFinal)) {
                            if ("Ljava/lang/String;".equals(wf.typeDesc) && !strs.contains(wf.name)) {
                                strs.add(wf.name);
                            }
                        }
                        if (strs.size() == 1) {
                            ctx.addField("TLRPC$Document", "mime_type", strs.get(0));
                            gotMime = true;
                        }
                    } else if (!gotAttrs && !m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1
                            && m.getInsnsSize() > 50) {
                        List<String> lists = new ArrayList<>();
                        for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(desc, m.name, m.paramDescs, docDescFinal)) {
                            if ("Ljava/util/ArrayList;".equals(rf.typeDesc) && !lists.contains(rf.name)) {
                                lists.add(rf.name);
                            }
                        }
                        if (lists.size() >= 2) {
                            ctx.addField("TLRPC$Document", "attributes", lists.get(lists.size() - 1));
                            gotAttrs = true;
                        }
                    }
                }
                return gotMime && gotAttrs;
            });
        }

        if (mediaDesc == null || MappingContext.hasFieldNamed(scanner, mediaDesc, "document")) {
            return;
        }
        String docFieldTmp = docDesc != null ? scanner.findSingleField(mediaDesc, false, docDesc) : null;
        if (docFieldTmp != null) {
            ctx.addField("TLRPC$MessageMedia", "document", docFieldTmp);
        }

        // 2. First locate TL_messageMediaDocument to map video/round/voice booleans and learn TLRPC$Photo type
        final String mediaDescFinal = mediaDesc;
        final String docFieldFinal = docFieldTmp;
        final String[] photoTypeHolder = new String[1];
        if (docFieldFinal != null) {
            scanner.findClassByPredicate(null, mediaDescFinal, (desc, fields, methods) -> {
                for (DexScanner.MethodInfo m : methods) {
                    if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 2
                            && "Z".equals(m.paramDescs[1])) {
                        boolean writesDoc = false;
                        List<String> bools = new ArrayList<>();
                        String coverType = null;
                        for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(desc, m.name, m.paramDescs, mediaDescFinal)) {
                            if (docFieldFinal.equals(wf.name)) {
                                writesDoc = true;
                            } else if ("Z".equals(wf.typeDesc) && !bools.contains(wf.name)) {
                                bools.add(wf.name);
                            } else if (coverType == null && scanner.isSubclassOf(wf.typeDesc, tlObjectDesc)) {
                                coverType = wf.typeDesc;
                            }
                        }
                        if (writesDoc && bools.size() >= 5) {
                            ctx.addField("TLRPC$MessageMedia", "video", bools.get(2));
                            ctx.addField("TLRPC$MessageMedia", "round", bools.get(3));
                            ctx.addField("TLRPC$MessageMedia", "voice", bools.get(4));
                            photoTypeHolder[0] = coverType;
                            return true;
                        }
                    }
                }
                return false;
            });
        }

        // 3. Single pass over TLRPC$MessageMedia subclasses to resolve Empty, Photo, Geo, WebPage, Contact, Story, Poll, Dice
        final String photoType = photoTypeHolder[0];
        scanner.findClassByPredicate(null, mediaDescFinal, (desc, fields, methods) -> {
            for (DexScanner.MethodInfo m : methods) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1
                        && m.getInsnsSize() <= 10 && m.containsConstInt(0x3ded6320)) {
                    ctx.addClass("org.telegram.tgnet.TLRPC$TL_messageMediaEmpty", desc);
                    continue;
                }
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 2
                        && "Z".equals(m.paramDescs[1])) {
                    List<DexScanner.FieldInfo> mWrites = scanner.getWrittenFieldsInMethod(desc, m.name, m.paramDescs, mediaDescFinal);
                    List<DexScanner.FieldInfo> allWrites = scanner.getWrittenFieldsInMethod(desc, m.name, m.paramDescs, null);
                    List<DexScanner.FieldInfo> sWrites = new ArrayList<>();
                    for (DexScanner.FieldInfo wf : allWrites) {
                        if (!mediaDescFinal.equals(wf.ownerDesc)) sWrites.add(wf);
                    }

                    List<String> mBools = new ArrayList<>();
                    List<String> mStrs = new ArrayList<>();
                    List<String> mLongs = new ArrayList<>();
                    List<DexScanner.FieldInfo> mTls = new ArrayList<>();
                    for (DexScanner.FieldInfo wf : mWrites) {
                        if ("Z".equals(wf.typeDesc) && !mBools.contains(wf.name)) {
                            mBools.add(wf.name);
                        } else if ("Ljava/lang/String;".equals(wf.typeDesc) && !mStrs.contains(wf.name)) {
                            mStrs.add(wf.name);
                        } else if ("J".equals(wf.typeDesc) && !mLongs.contains(wf.name)) {
                            mLongs.add(wf.name);
                        } else if (scanner.isSubclassOf(wf.typeDesc, tlObjectDesc)) {
                            boolean dup = false;
                            for (DexScanner.FieldInfo x : mTls) {
                                if (x.name.equals(wf.name)) {
                                    dup = true;
                                    break;
                                }
                            }
                            if (!dup) mTls.add(wf);
                        }
                    }

                    // Photo (TL_messageMediaPhoto)
                    if (!ctx.fieldMap.containsKey("TLRPC$MessageMedia#photo")
                            && mBools.size() <= 3 && mStrs.isEmpty() && sWrites.isEmpty()) {
                        for (DexScanner.FieldInfo tf : mTls) {
                            if ((photoType != null && photoType.equals(tf.typeDesc))
                                    || (photoType == null && mTls.size() == 1
                                    && (docFieldFinal == null || !docFieldFinal.equals(tf.name))
                                    && scanner.getFields(tf.typeDesc).size() >= 10)) {
                                ctx.addField("TLRPC$MessageMedia", "photo", tf.name);
                                break;
                            }
                        }
                    }

                    // Geo (TL_messageMediaGeo: single GeoPoint TLObject field with 2 double fields lat/_long)
                    if (!ctx.fieldMap.containsKey("TLRPC$MessageMedia#geo")
                            && mWrites.size() == 1 && mTls.size() == 1 && sWrites.isEmpty()
                            && m.getInsnsSize() < 25) {
                        int doubles = 0;
                        for (DexScanner.FieldInfo gf : scanner.getFields(mTls.get(0).typeDesc)) {
                            if (!gf.isStatic && "D".equals(gf.typeDesc)) doubles++;
                        }
                        if (doubles == 2) {
                            ctx.addField("TLRPC$MessageMedia", "geo", mTls.get(0).name);
                        }
                    }

                    // WebPage (TL_messageMediaWebPage: 4 booleans + 1 TLObject webpage)
                    if (!ctx.fieldMap.containsKey("TLRPC$MessageMedia#webpage")
                            && mBools.size() == 4 && mTls.size() == 1 && mStrs.isEmpty() && sWrites.isEmpty()) {
                        ctx.addField("TLRPC$MessageMedia", "webpage", mTls.get(0).name);
                        ctx.addClass(ClassNames.TLRPC_MESSAGE_MEDIA_WEBPAGE, desc);
                    }

                    // Contact (TL_messageMediaContact: 4 strings + 1 long)
                    if (!ctx.fieldMap.containsKey("TLRPC$MessageMedia#phone_number")
                            && mStrs.size() == 4 && mLongs.size() == 1 && mBools.isEmpty()
                            && mTls.isEmpty() && sWrites.isEmpty()) {
                        ctx.addField("TLRPC$MessageMedia", "phone_number", mStrs.get(0));
                        ctx.addField("TLRPC$MessageMedia", "first_name", mStrs.get(1));
                        ctx.addField("TLRPC$MessageMedia", "last_name", mStrs.get(2));
                        ctx.addField("TLRPC$MessageMedia", "user_id", mLongs.get(0));
                    }

                    // Story (TL_messageMediaStory: 1 boolean + peer + storyItem)
                    if (!ctx.fieldMap.containsKey("TLRPC$MessageMedia#storyItem")
                            && peerDesc != null && mBools.size() == 1 && mTls.size() == 2 && sWrites.isEmpty()) {
                        boolean hasPeer = false;
                        String storyField = null;
                        for (DexScanner.FieldInfo tf : mTls) {
                            if (peerDesc.equals(tf.typeDesc)) hasPeer = true;
                            else storyField = tf.name;
                        }
                        if (hasPeer && storyField != null) {
                            ctx.addField("TLRPC$MessageMedia", "storyItem", storyField);
                        }
                    }

                    // Poll (TL_messageMediaPoll: own attached_media field of type TLRPC$MessageMedia)
                    if (!ctx.classMap.containsKey("org.telegram.tgnet.TLRPC$TL_messageMediaPoll")) {
                        for (DexScanner.FieldInfo sw : sWrites) {
                            if (mediaDescFinal.equals(sw.typeDesc)) {
                                ctx.addClass("org.telegram.tgnet.TLRPC$TL_messageMediaPoll", desc);
                                break;
                            }
                        }
                    }

                    // Dice (TL_messageMediaDice: flags on base + own int + own String emoticon)
                    if (!ctx.classMap.containsKey("org.telegram.tgnet.TLRPC$TL_messageMediaDice")
                            && mWrites.size() == 1 && "I".equals(mWrites.get(0).typeDesc)
                            && sWrites.size() >= 2 && sWrites.size() <= 3) {
                        boolean hasInt = false;
                        boolean hasStr = false;
                        for (DexScanner.FieldInfo sw : sWrites) {
                            if ("I".equals(sw.typeDesc)) hasInt = true;
                            if ("Ljava/lang/String;".equals(sw.typeDesc)) hasStr = true;
                        }
                        if (hasInt && hasStr) {
                            ctx.addClass("org.telegram.tgnet.TLRPC$TL_messageMediaDice", desc);
                        }
                    }
                }
            }
            return false;
        });
    }

    private static String findTlBaseClass(DexScanner scanner, String subDesc, String tlObjectDesc) {
        if (subDesc == null || tlObjectDesc == null) return null;
        String cur = scanner.getSuperClass(subDesc);
        if (cur == null || tlObjectDesc.equals(cur) || "Ljava/lang/Object;".equals(cur)) {
            return null;
        }
        for (int hop = 0; hop < 4; hop++) {
            String sup = scanner.getSuperClass(cur);
            if (sup == null || tlObjectDesc.equals(sup) || "Ljava/lang/Object;".equals(sup)) {
                return cur;
            }
            cur = sup;
        }
        return cur;
    }

    private static final class TlMergeProbe {
        final DexScanner.TlSwitchInfo switchInfo;
        final int distinctCtors;

        TlMergeProbe(DexScanner.TlSwitchInfo switchInfo, int distinctCtors) {
            this.switchInfo = switchInfo;
            this.distinctCtors = distinctCtors;
        }
    }

    private static TlMergeProbe probeTlMerge(DexScanner scanner, String desc, Integer matchedCtor) {
        DexScanner.MethodInfo serMethod = findSerializeMethod(scanner, desc, matchedCtor);
        if (serMethod == null) return null;
        return new TlMergeProbe(serMethod.extractTlSwitchInfo(), serMethod.countDistinctTlConstructors());
    }

    private static DexScanner.MethodInfo findSerializeMethod(
            DexScanner scanner, String desc, Integer matchedCtor) {
        DexScanner.MethodInfo fallback = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(desc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 1
                    || m.name.startsWith("<")) continue;
            if ("serializeToStream".equals(m.name)) {
                return m;
            }
            if (fallback == null && matchedCtor != null && m.containsConstInt(matchedCtor)) {
                fallback = m;
            }
        }
        return fallback;
    }

    private static void resolveReadPeerField(
            MappingContext ctx, DexScanner scanner, String readDesc, String keyPrefix) {
        if (readDesc == null || MappingContext.hasFieldNamed(scanner, readDesc, "peer")) return;
        String resolvedInputPeerDesc = ctx.resolvedDescOrRaw("org.telegram.tgnet.TLRPC$InputPeer");
        for (DexScanner.FieldInfo f : scanner.getFields(readDesc)) {
            if (f.isStatic) continue;
            if (resolvedInputPeerDesc.equals(f.typeDesc)) {
                ctx.addField(keyPrefix, "peer", f.name);
                return;
            }
        }
    }

    private static void resolveReadSavedHistoryPeers(
            MappingContext ctx, DexScanner scanner, String savedHistDesc, int ctorId) {
        if (savedHistDesc == null) return;
        if (MappingContext.hasFieldNamed(scanner, savedHistDesc, "parent_peer")
                && MappingContext.hasFieldNamed(scanner, savedHistDesc, "peer")) {
            return;
        }
        for (DexScanner.MethodInfo m : scanner.getMethods(savedHistDesc)) {
            if (m.codeOff == 0 || m.isStatic || !"V".equals(m.returnDesc)
                    || m.paramDescs.length != 1 || m.name.startsWith("<")) {
                continue;
            }
            if (!m.containsConstInt(ctorId)) continue;
            List<String> fields = scanner.getReadObjectFieldsAfterConstInt(
                    savedHistDesc, m.name, m.paramDescs, savedHistDesc, ctorId, 2);
            if (fields.size() >= 2) {
                ctx.addField("TLRPC$TL_messages_readSavedHistory", "parent_peer", fields.get(0));
                ctx.addField("TLRPC$TL_messages_readSavedHistory", "peer", fields.get(1));
                return;
            }
        }
    }

    static void resolveObfuscatedChatFlags(MappingContext ctx, DexScanner scanner) {
        String chatDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_CHAT);
        if (chatDesc == null || MappingContext.hasFieldNamed(scanner, chatDesc, "broadcast")
                || ctx.fieldMap.containsKey("TLRPC$Chat#noforwards")) {
            return;
        }
        final AtomicReference<List<String>> bestBools = new AtomicReference<>();
        final AtomicReference<List<String>> bestLongs = new AtomicReference<>();
        final AtomicReference<List<String>> bestStrings = new AtomicReference<>();
        final AtomicReference<List<String>> bestLists = new AtomicReference<>();
        scanner.findClassByPredicate(null, (desc, fields, methods) -> {
            if (!chatDesc.equals(desc) && !scanner.isSubclassOf(desc, chatDesc)) return false;
            for (DexScanner.MethodInfo m : methods) {
                if (!m.isStatic && "V".equals(m.returnDesc)
                        && m.paramDescs.length == 2 && "Z".equals(m.paramDescs[1])
                        && m.getInsnsSize() > 200) {
                    List<String> bools = new ArrayList<>();
                    List<String> longs = new ArrayList<>();
                    List<String> strings = new ArrayList<>();
                    List<String> lists = new ArrayList<>();
                    for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(desc, m.name, m.paramDescs, chatDesc)) {
                        if ("Z".equals(wf.typeDesc) && !bools.contains(wf.name)) {
                            bools.add(wf.name);
                        } else if ("J".equals(wf.typeDesc) && !longs.contains(wf.name)) {
                            longs.add(wf.name);
                        } else if ("Ljava/lang/String;".equals(wf.typeDesc) && !strings.contains(wf.name)) {
                            strings.add(wf.name);
                        } else if ("Ljava/util/ArrayList;".equals(wf.typeDesc) && !lists.contains(wf.name)) {
                            lists.add(wf.name);
                        }
                    }
                    List<String> cur = bestBools.get();
                    if (bools.size() >= 20 && (cur == null || bools.size() > cur.size())) {
                        bestBools.set(bools);
                        bestLongs.set(longs);
                        bestStrings.set(strings);
                        bestLists.set(lists);
                    }
                }
            }
            return false;
        });
        List<String> bools = bestBools.get();
        if (bools != null && bools.size() > 4) {
            ctx.addField("TLRPC$Chat", "broadcast", bools.get(2));
            ctx.addField("TLRPC$Chat", "megagroup", bools.get(4));
            if (bools.size() > 16) {
                ctx.addField("TLRPC$Chat", "noforwards", bools.get(16));
            }
        }
        List<String> longs = bestLongs.get();
        if (longs != null && !longs.isEmpty()) {
            ctx.addField("TLRPC$Chat", "id", longs.get(0));
            if (longs.size() >= 2) {
                ctx.addField("TLRPC$Chat", "access_hash", longs.get(1));
            }
        }
        List<String> strings = bestStrings.get();
        if (strings != null && !strings.isEmpty()) {
            ctx.addField("TLRPC$Chat", "title", strings.get(0));
            if (strings.size() >= 2) {
                ctx.addField("TLRPC$Chat", "username", strings.get(1));
            }
        }
        List<String> lists = bestLists.get();
        if (lists != null && lists.size() >= 2) {
            ctx.addField("TLRPC$Chat", "usernames", lists.get(1));
        }
    }


    static void resolveSQLite(MappingContext ctx, DexScanner scanner) {
        String dbDesc = "Lorg/telegram/SQLite/SQLiteDatabase;";
        String cursorDesc = "Lorg/telegram/SQLite/SQLiteCursor;";
        String stmtDesc = "Lorg/telegram/SQLite/SQLitePreparedStatement;";
        if (scanner.getMethods(dbDesc).isEmpty()) return;

        ctx.addMethod("SQLiteDatabase", "queryFinalized",
                scanner.findSingleMethod(dbDesc, false, cursorDesc, "Ljava/lang/String;", "[Ljava/lang/Object;"));
        ctx.addMethod("SQLiteDatabase", "executeFast",
                scanner.findSingleMethod(dbDesc, false, stmtDesc, "Ljava/lang/String;"));

        if (!scanner.getMethods(cursorDesc).isEmpty()) {
            ctx.addMethod("SQLiteCursor", "next", scanner.findSingleMethod(cursorDesc, false, "Z"));
            ctx.addMethod("SQLiteCursor", "byteBufferValue",
                    scanner.findSingleMethod(cursorDesc, false, "Lorg/telegram/tgnet/NativeByteBuffer;", "I"));

            String intValMeth = null;
            if (MappingContext.hasMethodNamed(scanner, cursorDesc, "intValue")) {
                intValMeth = "intValue";
            } else {
                for (DexScanner.MethodInfo m : scanner.getMethods(cursorDesc)) {
                    if (!m.isStatic && "I".equals(m.returnDesc) && m.paramDescs.length == 1 && "I".equals(m.paramDescs[0])) {
                        for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(cursorDesc, m.name, m.paramDescs, cursorDesc)) {
                            if ("columnIntValue".equals(ref.name) && "I".equals(ref.returnDesc)
                                    && ref.paramDescs.length == 2 && "J".equals(ref.paramDescs[0]) && "I".equals(ref.paramDescs[1])) {
                                intValMeth = m.name;
                                break;
                            }
                        }
                        if (intValMeth != null) break;
                    }
                }
            }
            ctx.addMethod("SQLiteCursor", "intValue", intValMeth);
            ctx.addMethod("SQLiteCursor", "longValue", scanner.findSingleMethod(cursorDesc, false, "J", "I"));

            for (DexScanner.MethodInfo m : scanner.getMethods(cursorDesc)) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 0) {
                    for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(cursorDesc, m.name, new String[0], stmtDesc)) {
                        if ("V".equals(ref.returnDesc) && ref.paramDescs.length == 0) {
                            ctx.addMethod("SQLiteCursor", "dispose", m.name);
                            ctx.addMethod("SQLitePreparedStatement", "dispose", ref.name);
                            break;
                        }
                    }
                }
            }
        }

        if (!scanner.getMethods(stmtDesc).isEmpty()) {
            ctx.addMethod("SQLitePreparedStatement", "bindByteBuffer",
                    scanner.findSingleMethod(stmtDesc, false, "V", "I", "Lorg/telegram/tgnet/NativeByteBuffer;"));
            ctx.addMethod("SQLitePreparedStatement", "bindInteger",
                    scanner.findSingleMethod(stmtDesc, false, "V", "I", "I"));
            ctx.addMethod("SQLitePreparedStatement", "bindLong",
                    scanner.findSingleMethod(stmtDesc, false, "V", "I", "J"));

            String requeryMeth = null;
            if (MappingContext.hasZeroArgMethodNamed(scanner, stmtDesc, "requery")) {
                requeryMeth = "requery";
            } else {
                for (DexScanner.MethodInfo m : scanner.getMethods(stmtDesc)) {
                    if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 0) {
                        for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(stmtDesc, m.name, new String[0], stmtDesc)) {
                            if ("reset".equals(ref.name) && ref.paramDescs.length == 1 && "J".equals(ref.paramDescs[0])) {
                                requeryMeth = m.name;
                                break;
                            }
                        }
                        if (requeryMeth != null) break;
                    }
                }
            }
            ctx.addMethod("SQLitePreparedStatement", "requery", requeryMeth);
            String stepMeth = MappingContext.hasZeroArgMethodNamed(scanner, stmtDesc, "step")
                    ? "step"
                    : scanner.findSingleMethod(stmtDesc, false, "I");
            if (stepMeth == null) {
                // Fallback when R8 changes step() return type to void (e.g. Nekogram)
                for (DexScanner.MethodInfo m : scanner.getMethods(stmtDesc)) {
                    if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 0) {
                        for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(stmtDesc, m.name, new String[0], stmtDesc)) {
                            if ("step".equals(ref.name) && ref.paramDescs.length == 1 && "J".equals(ref.paramDescs[0])) {
                                stepMeth = m.name;
                                break;
                            }
                        }
                        if (stepMeth != null) break;
                    }
                }
            }
            ctx.addMethod("SQLitePreparedStatement", "step", stepMeth);
        }
    }


    static void resolveDialogMessageField(MappingContext ctx, DexScanner scanner, String msgCtrlDesc, String deleteMeth) {
        // 1. Mixed-mode raw field preservation
        for (DexScanner.FieldInfo f : scanner.getFields(msgCtrlDesc)) {
            if (!f.isStatic && "dialogMessage".equals(f.name)) {
                String getLong = findLongSparseArrayGet(scanner, f.typeDesc);
                if (getLong != null) {
                    ctx.addClass(ClassNames.LONG_SPARES_ARRAY, f.typeDesc);
                    ctx.addMethod("LongSparseArray", "get", getLong);
                    ctx.addField("MessagesController", "dialogMessage", f.name);
                    return;
                }
            }
        }

        // 2. Map all candidate LongSparseArray fields on MessagesController
        Map<String, String> lsaFieldTypes = new HashMap<>();
        Map<String, String> lsaTypeGetMethod = new HashMap<>();
        for (DexScanner.FieldInfo f : scanner.getFields(msgCtrlDesc)) {
            if (!f.isStatic && !f.typeDesc.startsWith("Lorg/telegram/")
                    && !f.typeDesc.startsWith("Landroid/") && !f.typeDesc.startsWith("Ljava/")) {
                String getLong = lsaTypeGetMethod.get(f.typeDesc);
                if (getLong == null && !lsaTypeGetMethod.containsKey(f.typeDesc)) {
                    getLong = findLongSparseArrayGet(scanner, f.typeDesc);
                    lsaTypeGetMethod.put(f.typeDesc, getLong);
                }
                if (getLong != null) {
                    lsaFieldTypes.put(f.name, f.typeDesc);
                }
            }
        }
        if (lsaFieldTypes.isEmpty()) return;

        // 3. Find dialogMessage via 2-arg helper (J, ArrayList) or (ArrayList, J)
        Set<String> delCalledNames = new HashSet<>();
        if (deleteMeth != null) {
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(msgCtrlDesc, deleteMeth, null, msgCtrlDesc)) {
                if (ref.paramDescs.length == 2
                        && (("J".equals(ref.paramDescs[0]) && "Ljava/util/ArrayList;".equals(ref.paramDescs[1]))
                        || ("Ljava/util/ArrayList;".equals(ref.paramDescs[0]) && "J".equals(ref.paramDescs[1])))) {
                    delCalledNames.add(ref.name);
                }
            }
        }

        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if (m.isStatic || m.paramDescs.length != 2 || !delCalledNames.contains(m.name)) continue;
            boolean isTwoArg = ("J".equals(m.paramDescs[0]) && "Ljava/util/ArrayList;".equals(m.paramDescs[1]))
                    || ("Ljava/util/ArrayList;".equals(m.paramDescs[0]) && "J".equals(m.paramDescs[1]));
            if (!isTwoArg) continue;
            int insns = m.getInsnsSize();
            if (insns < 20 || insns > 220) continue;

            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(msgCtrlDesc, m.name, m.paramDescs, msgCtrlDesc)) {
                if (lsaFieldTypes.containsKey(rf.name)) {
                    String lsaType = lsaFieldTypes.get(rf.name);
                    ctx.addClass(ClassNames.LONG_SPARES_ARRAY, lsaType);
                    ctx.addMethod("LongSparseArray", "get", lsaTypeGetMethod.get(lsaType));
                    ctx.addField("MessagesController", "dialogMessage", rf.name);
                    return;
                }
            }
        }
    }

    static String findLongSparseArrayGet(DexScanner scanner, String lsaDesc) {
        String fallback = null;
        for (DexScanner.MethodInfo lm : scanner.getMethods(lsaDesc)) {
            if (!lm.isStatic && "Ljava/lang/Object;".equals(lm.returnDesc)
                    && lm.paramDescs.length == 1 && "J".equals(lm.paramDescs[0])) {
                if ("get".equals(lm.name)) return "get";
                if (fallback == null) fallback = lm.name;
            }
        }
        return fallback;
    }


    static void resolveMessagesControllerExtras(MappingContext ctx, DexScanner scanner, String msgCtrlDesc) {
        String checkPromo = scanner.findMethodByString(msgCtrlDesc, "proxyDialogAddress", false, "V", "Z");
        if (checkPromo != null) {
            ctx.addMethod("MessagesController", "checkPromoInfoInternal", checkPromo);
            for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(msgCtrlDesc, checkPromo, new String[]{"Z"}, msgCtrlDesc)) {
                if (mr.paramDescs.length == 0 && "Landroid/content/SharedPreferences;".equals(mr.returnDesc)) {
                    ctx.addMethod("MessagesController", "getGlobalMainSettings", mr.name);
                    break;
                }
            }
        }

        String promoDlgField = scanner.findSingleField(msgCtrlDesc, false,
                ctx.resolvedDescOrRaw("org.telegram.tgnet.TLRPC$Dialog"));
        if (promoDlgField != null) {
            for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
                if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 0
                        || m.name.startsWith("lambda$")) continue;
                for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(msgCtrlDesc, m.name, new String[0], msgCtrlDesc)) {
                    if (promoDlgField.equals(wf.name)) {
                        ctx.addMethod("MessagesController", "removePromoDialog", m.name);
                        break;
                    }
                }
            }
        }

        String userDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_USER);
        String storyEntitiesUser = null;
        String entitiesStrField = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 1
                    && userDesc.equals(m.paramDescs[0])
                    && m.usesString("disabled") && m.usesString("premium") && m.usesString("enabled")) {
                storyEntitiesUser = m.name;
                break;
            }
        }
        if (storyEntitiesUser != null) {
            ctx.addMethod("MessagesController", "storyEntitiesAllowed2", storyEntitiesUser);
            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(msgCtrlDesc, storyEntitiesUser, new String[]{userDesc}, msgCtrlDesc)) {
                if ("Ljava/lang/String;".equals(rf.typeDesc)) {
                    entitiesStrField = rf.name;
                    break;
                }
            }
        }
        List<DexScanner.MethodInfo> zeroArgStoryMethods = new ArrayList<>();
        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 0
                    && m.usesString("disabled") && m.usesString("premium") && m.usesString("enabled")) {
                zeroArgStoryMethods.add(m);
            }
        }
        String entitiesZeroMethod = null;
        if (entitiesStrField != null) {
            for (DexScanner.MethodInfo m : zeroArgStoryMethods) {
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(msgCtrlDesc, m.name, new String[0], msgCtrlDesc)) {
                    if (entitiesStrField.equals(rf.name)) {
                        entitiesZeroMethod = m.name;
                        break;
                    }
                }
                if (entitiesZeroMethod != null) break;
            }
        } else if (storyEntitiesUser != null && !zeroArgStoryMethods.isEmpty()) {
            // In R8-inlined builds (e.g. Telegram 13.4.0), match the unique config-entry field read by both storyEntitiesAllowed(User) and storyEntitiesAllowed()
            Set<String> userFields = new HashSet<>();
            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(msgCtrlDesc, storyEntitiesUser, new String[]{userDesc}, null)) {
                if (rf.typeDesc != null && rf.typeDesc.startsWith("L")
                        && !rf.typeDesc.startsWith("Ljava/") && !rf.typeDesc.equals(userDesc)) {
                    userFields.add(rf.name + ":" + rf.typeDesc);
                }
            }
            Map<String, List<String>> fieldToZeroMethods = new HashMap<>();
            for (DexScanner.MethodInfo m : zeroArgStoryMethods) {
                Set<String> seen = new HashSet<>();
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(msgCtrlDesc, m.name, new String[0], null)) {
                    String key = rf.name + ":" + rf.typeDesc;
                    if (userFields.contains(key) && seen.add(key)) {
                        fieldToZeroMethods.computeIfAbsent(key, k -> new ArrayList<>()).add(m.name);
                    }
                }
            }
            int bestShareCount = Integer.MAX_VALUE;
            for (Map.Entry<String, List<String>> e : fieldToZeroMethods.entrySet()) {
                int cnt = e.getValue().size();
                if (cnt > 0 && cnt < bestShareCount) {
                    bestShareCount = cnt;
                    entitiesZeroMethod = e.getValue().get(0);
                }
            }
        }
        if (entitiesZeroMethod != null) {
            ctx.addMethod("MessagesController", "storyEntitiesAllowed", entitiesZeroMethod);
        }
        String storiesEnabledMethod = null;
        if (MappingContext.hasMethodNamed(scanner, msgCtrlDesc, "storiesEnabled")) {
            for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
                if (!m.isStatic && "storiesEnabled".equals(m.name)
                        && "Z".equals(m.returnDesc) && m.paramDescs.length == 0) {
                    storiesEnabledMethod = m.name;
                    break;
                }
            }
        }
        if (storiesEnabledMethod == null) {
            for (DexScanner.MethodInfo m : zeroArgStoryMethods) {
                if (m.name.equals(entitiesZeroMethod)) continue;
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(msgCtrlDesc, m.name, new String[0], msgCtrlDesc)) {
                    if ("Ljava/lang/String;".equals(rf.typeDesc)) {
                        storiesEnabledMethod = m.name;
                        break;
                    }
                }
                if (storiesEnabledMethod != null) break;
            }
        }
        if (storiesEnabledMethod == null) {
            for (DexScanner.MethodInfo m : zeroArgStoryMethods) {
                if (!m.name.equals(entitiesZeroMethod)) {
                    storiesEnabledMethod = m.name;
                    break;
                }
            }
        }
        if (storiesEnabledMethod != null) {
            ctx.addMethod("MessagesController", "storiesEnabled", storiesEnabledMethod);
        }
    }

    static void resolvePinnedDialogsMappings(
            MappingContext ctx, DexScanner scanner, String msgCtrlDesc, String msgStorageDesc) {
        if (msgCtrlDesc == null) return;

        String togglePinDesc = ctx.resolvedDescOrRaw(ClassNames.TL_MESSAGES_TOGGLE_DIALOG_PIN);
        String reorderPinDesc = ctx.resolvedDescOrRaw(ClassNames.TL_MESSAGES_REORDER_PINNED_DIALOGS);
        String lsaDesc = ctx.resolvedDescOrRaw(ClassNames.LONG_SPARES_ARRAY);

        // 1. MessagesController#pinDialog(long, boolean, InputPeer, long) -> boolean
        DexScanner.MethodInfo pinDialogMethod = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 4
                    && "J".equals(m.paramDescs[0]) && "Z".equals(m.paramDescs[1]) && "J".equals(m.paramDescs[3])) {
                if ("pinDialog".equals(m.name)) {
                    pinDialogMethod = m;
                    break;
                }
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                        msgCtrlDesc, m.name, m.paramDescs, togglePinDesc)) {
                    if ("<init>".equals(ref.name)) {
                        pinDialogMethod = m;
                        break;
                    }
                }
                if (pinDialogMethod != null) break;
            }
        }
        if (pinDialogMethod != null) {
            ctx.addMethod("MessagesController", "pinDialog", pinDialogMethod.name);

            // dialogs_dict
            if (MappingContext.hasFieldNamed(scanner, msgCtrlDesc, "dialogs_dict")) {
                ctx.addField("MessagesController", "dialogs_dict", "dialogs_dict");
            } else {
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                        msgCtrlDesc, pinDialogMethod.name, pinDialogMethod.paramDescs, msgCtrlDesc)) {
                    if (lsaDesc.equals(rf.typeDesc)) {
                        ctx.addField("MessagesController", "dialogs_dict", rf.name);
                        break;
                    }
                }
            }

            // getDialogs(int) and sortDialogs(LongSparseArray)
            String getDialogsMeth = MappingContext.hasMethodNamed(scanner, msgCtrlDesc, "getDialogs")
                    ? "getDialogs" : null;
            String sortDialogsMeth = MappingContext.hasMethodNamed(scanner, msgCtrlDesc, "sortDialogs")
                    ? "sortDialogs" : null;
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    msgCtrlDesc, pinDialogMethod.name, pinDialogMethod.paramDescs, msgCtrlDesc)) {
                if (getDialogsMeth == null && "Ljava/util/ArrayList;".equals(ref.returnDesc)
                        && ref.paramDescs.length == 1 && "I".equals(ref.paramDescs[0])) {
                    getDialogsMeth = ref.name;
                } else if (sortDialogsMeth == null && "V".equals(ref.returnDesc)
                        && ref.paramDescs.length == 1 && lsaDesc.equals(ref.paramDescs[0])) {
                    sortDialogsMeth = ref.name;
                }
            }
            if (getDialogsMeth != null) ctx.addMethod("MessagesController", "getDialogs", getDialogsMeth);
            if (sortDialogsMeth != null) ctx.addMethod("MessagesController", "sortDialogs", sortDialogsMeth);
        }

        // 2. MessagesController#reorderPinnedDialogs(int, ArrayList, long) or (int, long, ArrayList)
        DexScanner.MethodInfo reorderMethod = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 3) continue;
            if (!"I".equals(m.paramDescs[0])) continue;
            boolean pairMatch = ("Ljava/util/ArrayList;".equals(m.paramDescs[1]) && "J".equals(m.paramDescs[2]))
                    || ("J".equals(m.paramDescs[1]) && "Ljava/util/ArrayList;".equals(m.paramDescs[2]));
            if (!pairMatch) continue;
            if ("reorderPinnedDialogs".equals(m.name)) {
                reorderMethod = m;
                break;
            }
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    msgCtrlDesc, m.name, m.paramDescs, reorderPinDesc)) {
                if ("<init>".equals(ref.name)) {
                    reorderMethod = m;
                    break;
                }
            }
            if (reorderMethod != null) break;
        }
        if (reorderMethod != null) {
            ctx.addMethod("MessagesController", "reorderPinnedDialogs", reorderMethod.name);
        }

        // 3. MessagesStorage#setDialogsPinned & putDialogsInternal & unpinAllDialogsExceptNew
        if (msgStorageDesc != null) {
            if (MappingContext.hasMethodNamed(scanner, msgStorageDesc, "setDialogsPinned")) {
                ctx.addMethod("MessagesStorage", "setDialogsPinned", "setDialogsPinned");
            } else if (reorderMethod != null) {
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                        msgCtrlDesc, reorderMethod.name, reorderMethod.paramDescs, msgStorageDesc)) {
                    if ("V".equals(ref.returnDesc) && ref.paramDescs.length == 2
                            && "Ljava/util/ArrayList;".equals(ref.paramDescs[0])
                            && "Ljava/util/ArrayList;".equals(ref.paramDescs[1])) {
                        ctx.addMethod("MessagesStorage", "setDialogsPinned", ref.name);
                        break;
                    }
                }
            }

            if (MappingContext.hasMethodNamed(scanner, msgStorageDesc, "putDialogsInternal")) {
                ctx.addMethod("MessagesStorage", "putDialogsInternal", "putDialogsInternal");
            } else {
                String tlDialogsRawDesc = DexScanner.javaToDesc(ClassNames.TL_MESSAGES_DIALOGS);
                DexScanner.MethodInfo fallbackPut3 = null;
                String fallbackDlgParam3 = null;
                for (DexScanner.MethodInfo m : scanner.getMethods(msgStorageDesc)) {
                    if (m.isStatic || !"V".equals(m.returnDesc)) continue;
                    int len = m.paramDescs.length;
                    if (len != 2 && len != 3) continue;
                    if (!(m.usesString("REPLACE INTO dialog_settings VALUES(?, ?)")
                            || m.usesString("REPLACE INTO dialogs VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"))) {
                        continue;
                    }
                    String dlgParam = null;
                    int intCount = 0;
                    int boolCount = 0;
                    for (String pd : m.paramDescs) {
                        if ("I".equals(pd)) {
                            intCount++;
                        } else if ("Z".equals(pd)) {
                            boolCount++;
                        } else if (dlgParam == null && (tlDialogsRawDesc.equals(pd)
                                || (pd.startsWith("L") && !pd.startsWith("Ljava/") && !pd.startsWith("Landroid/")))) {
                            dlgParam = pd;
                        }
                    }
                    if (len == 2 && intCount == 1 && dlgParam != null) {
                        ctx.addMethod("MessagesStorage", "putDialogsInternal", m.name);
                        if (!tlDialogsRawDesc.equals(dlgParam)) {
                            ctx.addClass(ClassNames.TL_MESSAGES_DIALOGS, dlgParam);
                        }
                        fallbackPut3 = null;
                        break;
                    } else if (len == 3 && intCount == 1 && boolCount == 1 && dlgParam != null
                            && fallbackPut3 == null) {
                        fallbackPut3 = m;
                        fallbackDlgParam3 = dlgParam;
                    }
                }
                if (fallbackPut3 != null && !ctx.methodMap.containsKey("MessagesStorage#putDialogsInternal")) {
                    ctx.addMethod("MessagesStorage", "putDialogsInternal", fallbackPut3.name);
                    if (!tlDialogsRawDesc.equals(fallbackDlgParam3)) {
                        ctx.addClass(ClassNames.TL_MESSAGES_DIALOGS, fallbackDlgParam3);
                    }
                }
            }
        }

        // 4. Direct int limit fields on MessagesController (Telegram <= 13.3 & forks)
        resolveLegacyPinnedLimitFields(ctx, scanner, msgCtrlDesc);

        boolean needUnpin = false;
        if (msgStorageDesc != null) {
            if (MappingContext.hasMethodNamed(scanner, msgStorageDesc, "unpinAllDialogsExceptNew")) {
                ctx.addMethod("MessagesStorage", "unpinAllDialogsExceptNew", "unpinAllDialogsExceptNew");
            } else {
                String unpinMethod = findUnpinAllExceptNewMethod(scanner, msgStorageDesc, msgStorageDesc);
                if (unpinMethod != null) {
                    ctx.addMethod("MessagesStorage", "unpinAllDialogsExceptNew", unpinMethod);
                } else {
                    needUnpin = true;
                }
            }
        }
        boolean needAppConfigInt = !ctx.fieldMap.containsKey("MessagesController#maxPinnedDialogsCountDefault");

        if (needAppConfigInt || needUnpin) {
            final boolean searchUnpinRunner = needUnpin;
            final String[] unpinRunnerHolder = new String[1];
            final String[] appConfigIntHolder = new String[1];
            scanner.findClassByPredicate(null, (desc, fields, methods) -> {
                if (unpinRunnerHolder[0] == null && searchUnpinRunner) {
                    for (DexScanner.MethodInfo m : methods) {
                        if ("run".equals(m.name) && "V".equals(m.returnDesc) && m.paramDescs.length == 0
                                && usesUnpinDialogsSql(m)) {
                            unpinRunnerHolder[0] = desc;
                            break;
                        }
                    }
                }
                if (appConfigIntHolder[0] == null && needAppConfigInt) {
                    for (DexScanner.MethodInfo m : methods) {
                        if (m.codeOff != 0 && m.usesString("pinned_dialogs_count_max_default")
                                && m.usesString("maxPinnedDialogsCountDefault")) {
                            DexScanner.FieldInfo fi = scanner.findInstanceFieldWrittenAfterString(
                                    desc, m.name, m.paramDescs, "maxPinnedDialogsCountDefault", desc, null, 12);
                            if (fi != null && fi.typeDesc != null && fi.typeDesc.startsWith("L")
                                    && !fi.typeDesc.startsWith("Ljava/") && !fi.typeDesc.startsWith("Landroid/")) {
                                appConfigIntHolder[0] = fi.typeDesc;
                                break;
                            }
                        }
                    }
                }
                boolean unpinDone = !searchUnpinRunner || unpinRunnerHolder[0] != null;
                boolean appCfgDone = !needAppConfigInt || appConfigIntHolder[0] != null;
                return unpinDone && appCfgDone;
            });

            if (searchUnpinRunner && unpinRunnerHolder[0] != null) {
                ctx.addClass(ClassNames.UNPIN_DIALOGS_RUNNABLE, unpinRunnerHolder[0]);
            }

            if (appConfigIntHolder[0] != null) {
                String intCfgDesc = appConfigIntHolder[0];
                ctx.addClass(ClassNames.APP_CONFIG_INT, intCfgDesc);
                String getIntMeth = scanner.findSingleMethod(intCfgDesc, false, "I");
                if (getIntMeth != null) {
                    ctx.addMethod("AppConfigInt", "get", getIntMeth);
                }
                String superCfgDesc = scanner.getSuperClass(intCfgDesc);
                if (superCfgDesc != null && !"Ljava/lang/Object;".equals(superCfgDesc)) {
                    String getKeyMeth = null;
                    for (DexScanner.MethodInfo sm : scanner.getMethods(superCfgDesc)) {
                        if (!sm.isStatic && "Ljava/lang/String;".equals(sm.returnDesc) && sm.paramDescs.length == 0) {
                            getKeyMeth = sm.name;
                            break;
                        }
                    }
                    if (getKeyMeth != null) {
                        ctx.addMethod("AppConfigInt", "getKey", getKeyMeth);
                    }
                }
            }
        }
    }

    private static String findUnpinAllExceptNewMethod(
            DexScanner scanner, String msgStorageDesc, String runnableOrOwnerDesc) {
        if (msgStorageDesc == null || runnableOrOwnerDesc == null) return null;
        if (msgStorageDesc.equals(runnableOrOwnerDesc)) {
            Set<String> helperLambdas = new HashSet<>();
            for (DexScanner.MethodInfo m : scanner.getMethods(msgStorageDesc)) {
                if (usesUnpinDialogsSql(m)) {
                    if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 2) {
                        boolean isSig = ("I".equals(m.paramDescs[0]) && "Ljava/util/ArrayList;".equals(m.paramDescs[1]))
                                || ("Ljava/util/ArrayList;".equals(m.paramDescs[0]) && "I".equals(m.paramDescs[1]));
                        if (isSig) {
                            return m.name;
                        }
                    }
                    helperLambdas.add(m.name);
                }
            }
            if (helperLambdas.isEmpty()) return null;
            for (DexScanner.MethodInfo m : scanner.getMethods(msgStorageDesc)) {
                if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 2) continue;
                boolean isSig = ("I".equals(m.paramDescs[0]) && "Ljava/util/ArrayList;".equals(m.paramDescs[1]))
                        || ("Ljava/util/ArrayList;".equals(m.paramDescs[0]) && "I".equals(m.paramDescs[1]));
                if (!isSig || helperLambdas.contains(m.name)) continue;
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                        msgStorageDesc, m.name, m.paramDescs, msgStorageDesc)) {
                    if (helperLambdas.contains(ref.name)) {
                        return m.name;
                    }
                }
            }
            return null;
        }
        // R8 often merges unrelated Runnables into a single synthetic class with a byte switch tag
        // and multiple <init> overloads. Mapping a caller on MessagesStorage in that case can mis-map
        // an unrelated method (e.g. putWallpapers); hook UNPIN_DIALOGS_RUNNABLE's constructor instead.
        if (isMergedRunnable(scanner, runnableOrOwnerDesc)) {
            return null;
        }
        for (DexScanner.MethodInfo m : scanner.getMethods(msgStorageDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 2) continue;
            boolean isSig = ("I".equals(m.paramDescs[0]) && "Ljava/util/ArrayList;".equals(m.paramDescs[1]))
                    || ("Ljava/util/ArrayList;".equals(m.paramDescs[0]) && "I".equals(m.paramDescs[1]));
            if (!isSig) continue;
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    msgStorageDesc, m.name, m.paramDescs, runnableOrOwnerDesc)) {
                if ("<init>".equals(ref.name)) {
                    return m.name;
                }
            }
        }
        return null;
    }

    private static boolean isMergedRunnable(DexScanner scanner, String runnableDesc) {
        for (DexScanner.FieldInfo f : scanner.getFields(runnableDesc)) {
            if (!f.isStatic && "B".equals(f.typeDesc)) {
                return true;
            }
        }
        int initCount = 0;
        for (DexScanner.MethodInfo m : scanner.getMethods(runnableDesc)) {
            if ("<init>".equals(m.name)) {
                initCount++;
                if (initCount > 1) return true;
            }
        }
        return false;
    }

    private static boolean usesUnpinDialogsSql(DexScanner.MethodInfo m) {
        return m.usesString("SELECT did, folder_id FROM dialogs WHERE pinned > 0 AND did NOT IN (")
                || m.usesString("SELECT did, folder_id FROM dialogs WHERE pinned > 0 AND did NOT IN (%s)");
    }

    private static void resolveLegacyPinnedLimitFields(
            MappingContext ctx, DexScanner scanner, String msgCtrlDesc) {
        if (MappingContext.hasFieldNamed(scanner, msgCtrlDesc, "maxPinnedDialogsCountDefault")) {
            ctx.addField("MessagesController", "maxPinnedDialogsCountDefault", "maxPinnedDialogsCountDefault");
            if (MappingContext.hasFieldNamed(scanner, msgCtrlDesc, "maxPinnedDialogsCountPremium")) {
                ctx.addField("MessagesController", "maxPinnedDialogsCountPremium", "maxPinnedDialogsCountPremium");
            }
            if (MappingContext.hasFieldNamed(scanner, msgCtrlDesc, "dialogFiltersPinnedLimitDefault")) {
                ctx.addField("MessagesController", "dialogFiltersPinnedLimitDefault", "dialogFiltersPinnedLimitDefault");
            }
            if (MappingContext.hasFieldNamed(scanner, msgCtrlDesc, "dialogFiltersPinnedLimitPremium")) {
                ctx.addField("MessagesController", "dialogFiltersPinnedLimitPremium", "dialogFiltersPinnedLimitPremium");
            }
            if (MappingContext.hasMethodNamed(scanner, msgCtrlDesc, "applyAppConfig")) {
                ctx.addMethod("MessagesController", "applyAppConfig", "applyAppConfig");
            }
            return;
        }

        String[][] pairs = {
                {"maxPinnedDialogsCountDefault", "pinned_dialogs_count_max_default", "maxPinnedDialogsCountDefault"},
                {"maxPinnedDialogsCountPremium", "pinned_dialogs_count_max_premium", "maxPinnedDialogsCountPremium"},
                {"dialogFiltersPinnedLimitDefault", "dialog_filters_pinned_limit_default", "dialogFiltersPinnedLimitDefault"},
                {"dialogFiltersPinnedLimitPremium", "dialog_filters_pinned_limit_premium", "dialogFiltersPinnedLimitPremium"}
        };
        String folderDefField = null;
        String folderPremField = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if (m.isStatic || m.codeOff == 0) continue;
            if (!"<init>".equals(m.name) && !"V".equals(m.returnDesc)) continue;
            if (!m.usesString("maxPinnedDialogsCountDefault")
                    && !m.usesString("pinned_dialogs_count_max_default")
                    && !m.usesString("maxPinnedDialogsCountPremium")
                    && !m.usesString("pinned_dialogs_count_max_premium")
                    && !m.usesString("dialogFiltersPinnedLimitDefault")
                    && !m.usesString("dialog_filters_pinned_limit_default")) {
                continue;
            }
            if (!"<init>".equals(m.name) && m.usesString("dialog_filters_pinned_limit_default")) {
                ctx.addMethod("MessagesController", "applyAppConfig", m.name);
            }
            for (String[] spec : pairs) {
                if (ctx.fieldMap.containsKey("MessagesController#" + spec[0])) continue;
                DexScanner.FieldInfo fi = scanner.findInstanceFieldWrittenAfterString(
                        msgCtrlDesc, m.name, m.paramDescs, spec[2], msgCtrlDesc, "I", 12);
                if (fi == null) {
                    fi = scanner.findInstanceFieldWrittenAfterString(
                            msgCtrlDesc, m.name, m.paramDescs, spec[1], msgCtrlDesc, "I", 12);
                }
                if (fi != null) {
                    ctx.addField("MessagesController", spec[0], fi.name);
                }
            }
            if (folderDefField == null && m.usesString("maxFolderPinnedDialogsCountDefault")) {
                DexScanner.FieldInfo fi = scanner.findInstanceFieldWrittenAfterString(
                        msgCtrlDesc, m.name, m.paramDescs, "maxFolderPinnedDialogsCountDefault", msgCtrlDesc, "I", 12);
                if (fi != null) folderDefField = fi.name;
            }
            if (folderPremField == null && m.usesString("maxFolderPinnedDialogsCountPremium")) {
                DexScanner.FieldInfo fi = scanner.findInstanceFieldWrittenAfterString(
                        msgCtrlDesc, m.name, m.paramDescs, "maxFolderPinnedDialogsCountPremium", msgCtrlDesc, "I", 12);
                if (fi != null) folderPremField = fi.name;
            }
        }

        // Fallback for forks (e.g. Telegraph) that omit the "maxPinnedDialogsCountDefault" pref string
        // in MessagesController.<init>: DialogsActivity's pin-limit check reads exactly
        // (maxPinnedDialogsCountDefault, maxPinnedDialogsCountPremium, maxFolderPinnedDialogsCountDefault, maxFolderPinnedDialogsCountPremium).
        String premField = ctx.fieldMap.get("MessagesController#maxPinnedDialogsCountPremium");
        if (!ctx.fieldMap.containsKey("MessagesController#maxPinnedDialogsCountDefault")
                && premField != null && folderDefField != null && folderPremField != null) {
            final String pF = premField;
            final String fdF = folderDefField;
            final String fpF = folderPremField;
            final String[] foundDef = new String[1];
            scanner.findClassByPredicate("Lorg/telegram/ui/", (desc, fs, ms) -> {
                for (DexScanner.MethodInfo m : ms) {
                    if (m.isStatic || m.codeOff == 0) continue;
                    Set<String> intFields = new HashSet<>();
                    for (DexScanner.FieldInfo fi : scanner.getReadInstanceFieldsInMethod(
                            desc, m.name, m.paramDescs, msgCtrlDesc)) {
                        if ("I".equals(fi.typeDesc)) {
                            intFields.add(fi.name);
                        }
                    }
                    if (intFields.size() == 4
                            && intFields.contains(pF)
                            && intFields.contains(fdF)
                            && intFields.contains(fpF)) {
                        intFields.remove(pF);
                        intFields.remove(fdF);
                        intFields.remove(fpF);
                        if (intFields.size() == 1) {
                            foundDef[0] = intFields.iterator().next();
                            return true;
                        }
                    }
                }
                return false;
            });
            if (foundDef[0] != null) {
                ctx.addField("MessagesController", "maxPinnedDialogsCountDefault", foundDef[0]);
            }
        }
    }

    static void resolveSponsoredMessagesMethod(MappingContext ctx, DexScanner scanner, String msgCtrlDesc, String reqDescHint) {
        if (msgCtrlDesc == null) return;
        String mappedReq = ctx.classMap.get(ClassNames.TL_MESSAGES_GET_SPONSORED_MESSAGES);
        String reqDesc = reqDescHint != null
                ? reqDescHint
                : (mappedReq != null
                    ? DexScanner.javaToDesc(mappedReq)
                    : DexScanner.javaToDesc(ClassNames.TL_MESSAGES_GET_SPONSORED_MESSAGES));
        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if (m.isStatic || m.paramDescs.length != 1 || !"J".equals(m.paramDescs[0])
                    || "V".equals(m.returnDesc) || m.returnDesc.length() <= 1) {
                continue;
            }
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(msgCtrlDesc, m.name, m.paramDescs, reqDesc)) {
                if ("<init>".equals(ref.name)) {
                    ctx.addMethod("MessagesController", "getSponsoredMessages", m.name);
                    return;
                }
            }
        }
    }

    private static void resolveSendStoryFields(
            MappingContext ctx, DexScanner scanner, String sendStoryDesc, String inputPeerDesc) {
        if (sendStoryDesc == null) return;
        DexScanner.MethodInfo serMethod = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(sendStoryDesc)) {
            if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1
                    && m.containsConstInt(0x8f9e6898)) {
                serMethod = m;
                break;
            }
        }
        if (serMethod == null) return;

        String flagsField = MappingContext.hasFieldNamed(scanner, sendStoryDesc, "flags") ? "flags" : null;
        if (flagsField == null) {
            for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                    sendStoryDesc, serMethod.name, serMethod.paramDescs, sendStoryDesc)) {
                if ("I".equals(wf.typeDesc)) {
                    flagsField = wf.name;
                    break;
                }
            }
        }
        String peerField = MappingContext.hasFieldNamed(scanner, sendStoryDesc, "peer") ? "peer" : null;
        String periodField = MappingContext.hasFieldNamed(scanner, sendStoryDesc, "period") ? "period" : null;
        if (peerField == null || periodField == null) {
            boolean seenLong = false;
            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                    sendStoryDesc, serMethod.name, serMethod.paramDescs, sendStoryDesc)) {
                if (peerField == null && inputPeerDesc != null && inputPeerDesc.equals(rf.typeDesc)) {
                    peerField = rf.name;
                }
                if ("J".equals(rf.typeDesc)) {
                    seenLong = true;
                } else if (seenLong && periodField == null && "I".equals(rf.typeDesc)
                        && !rf.name.equals(flagsField)) {
                    periodField = rf.name;
                }
            }
        }
        if (flagsField != null) {
            ctx.addField("TL_stories$TL_stories_sendStory", "flags", flagsField);
        }
        if (peerField != null) {
            ctx.addField("TL_stories$TL_stories_sendStory", "peer", peerField);
        }
        if (periodField != null) {
            ctx.addField("TL_stories$TL_stories_sendStory", "period", periodField);
        }
    }

    private static String findNthReadFieldInSerialize(
            DexScanner scanner, String subDesc, String ownerDesc, String typeDesc, int targetIndex) {
        if (subDesc == null || ownerDesc == null || typeDesc == null || targetIndex < 0) return null;
        for (DexScanner.MethodInfo m : scanner.getMethods(subDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 1) continue;
            List<String> seen = new ArrayList<>();
            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                    subDesc, m.name, m.paramDescs, ownerDesc)) {
                if (typeDesc.equals(rf.typeDesc) && !seen.contains(rf.name)) {
                    seen.add(rf.name);
                    if (seen.size() - 1 == targetIndex) {
                        return rf.name;
                    }
                }
            }
        }
        return null;
    }

}
