package com.magiii.televipnext.settings.host;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.Adler32;

/**
 * Generates an in-memory DEX 035 binary defining a single {@code public final} subclass
 * of an obfuscated Telegram {@code BaseFragment}.
 */
public final class MinimalDexBuilder {

    public static final String FIELD_CREATE_VIEW_FN = "createViewFn";
    public static final String FIELD_ON_BACK_FN = "onBackFn";
    public static final String FIELD_SWIPE_BACK_FN = "swipeBackFn";
    public static final String FIELD_ON_RESUME_FN = "onResumeFn";
    public static final String FIELD_ON_DESTROY_FN = "onDestroyFn";

    private static final String DESC_BUNDLE = "Landroid/os/Bundle;";
    private static final String DESC_CONTEXT = "Landroid/content/Context;";
    private static final String DESC_VIEW = "Landroid/view/View;";
    private static final String DESC_MOTION_EVENT = "Landroid/view/MotionEvent;";
    private static final String DESC_OBJECT = "Ljava/lang/Object;";
    private static final String DESC_FUNCTION = "Ljava/util/function/Function;";
    private static final String DESC_INT_PREDICATE = "Ljava/util/function/IntPredicate;";
    private static final String DESC_PREDICATE = "Ljava/util/function/Predicate;";
    private static final String DESC_RUNNABLE = "Ljava/lang/Runnable;";

    private static final int ACC_PUBLIC = 0x0001;
    private static final int ACC_FINAL = 0x0010;
    private static final int ACC_CONSTRUCTOR = 0x10000;

    private MinimalDexBuilder() {}

    public static final class HostFragmentSpec {
        public final String classDesc;
        public final String superDesc;
        public final String actionBarDesc;
        public final String createViewMethod;
        public final String createActionBarMethod;
        public final String onBackPressedMethod;
        public final String isSwipeBackEnabledMethod;
        public final String onResumeMethod;
        public final String onFragmentDestroyMethod;
        public final String isSupportEdgeToEdgeMethod;
        public final String drawEdgeNavigationBarMethod;

        public HostFragmentSpec(
                String classDesc,
                String superDesc,
                String actionBarDesc,
                String createViewMethod,
                String createActionBarMethod,
                String onBackPressedMethod,
                String isSwipeBackEnabledMethod,
                String onResumeMethod,
                String onFragmentDestroyMethod,
                String isSupportEdgeToEdgeMethod,
                String drawEdgeNavigationBarMethod) {
            this.classDesc = classDesc;
            this.superDesc = superDesc;
            this.actionBarDesc = actionBarDesc;
            this.createViewMethod = createViewMethod;
            this.createActionBarMethod = createActionBarMethod;
            this.onBackPressedMethod = onBackPressedMethod;
            this.isSwipeBackEnabledMethod = isSwipeBackEnabledMethod;
            this.onResumeMethod = onResumeMethod;
            this.onFragmentDestroyMethod = onFragmentDestroyMethod;
            this.isSupportEdgeToEdgeMethod = isSupportEdgeToEdgeMethod;
            this.drawEdgeNavigationBarMethod = drawEdgeNavigationBarMethod;
        }
    }

    private static final class ProtoKey {
        final String ret;
        final String[] params;
        final String shorty;

        ProtoKey(String ret, String... params) {
            this.ret = ret;
            this.params = params;
            StringBuilder sb = new StringBuilder(1 + params.length);
            sb.append(toShorty(ret));
            for (String p : params) {
                sb.append(toShorty(p));
            }
            this.shorty = sb.toString();
        }

        private static char toShorty(String desc) {
            char c = desc.charAt(0);
            return (c == 'L' || c == '[') ? 'L' : c;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ProtoKey)) return false;
            ProtoKey k = (ProtoKey) o;
            return ret.equals(k.ret) && Arrays.equals(params, k.params);
        }

        @Override
        public int hashCode() {
            return 31 * ret.hashCode() + Arrays.hashCode(params);
        }
    }

    private static final class FieldKey {
        final String owner;
        final String name;
        final String type;

        FieldKey(String owner, String name, String type) {
            this.owner = owner;
            this.name = name;
            this.type = type;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof FieldKey)) return false;
            FieldKey k = (FieldKey) o;
            return owner.equals(k.owner) && name.equals(k.name) && type.equals(k.type);
        }

        @Override
        public int hashCode() {
            return 31 * (31 * owner.hashCode() + name.hashCode()) + type.hashCode();
        }
    }

    private static final class MethodKey {
        final String owner;
        final String name;
        final ProtoKey proto;

        MethodKey(String owner, String name, ProtoKey proto) {
            this.owner = owner;
            this.name = name;
            this.proto = proto;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof MethodKey)) return false;
            MethodKey k = (MethodKey) o;
            return owner.equals(k.owner) && name.equals(k.name) && proto.equals(k.proto);
        }

        @Override
        public int hashCode() {
            return 31 * (31 * owner.hashCode() + name.hashCode()) + proto.hashCode();
        }
    }

    private static final class CodeSpec {
        final int regs;
        final int ins;
        final int outs;
        final short[] insns;
        int offset;

        CodeSpec(int regs, int ins, int outs, short[] insns) {
            this.regs = regs;
            this.ins = ins;
            this.outs = outs;
            this.insns = insns;
        }
    }

    private static final class EncodedMethodSpec {
        final MethodKey key;
        final int accessFlags;
        final CodeSpec code;

        EncodedMethodSpec(MethodKey key, int accessFlags, CodeSpec code) {
            this.key = key;
            this.accessFlags = accessFlags;
            this.code = code;
        }
    }

    public static byte[] buildHostFragmentDex(HostFragmentSpec spec) {
        if (spec == null || spec.classDesc == null || spec.superDesc == null || spec.createViewMethod == null) {
            throw new IllegalArgumentException("HostFragmentSpec requires classDesc, superDesc, and createViewMethod");
        }

        Set<String> strings = new LinkedHashSet<>();
        Set<String> types = new LinkedHashSet<>();
        Set<ProtoKey> protos = new LinkedHashSet<>();
        Set<FieldKey> fields = new LinkedHashSet<>();
        Set<MethodKey> methods = new LinkedHashSet<>();

        // Declare callback fields on host class
        FieldKey fCreateView = new FieldKey(spec.classDesc, FIELD_CREATE_VIEW_FN, DESC_FUNCTION);
        FieldKey fOnBack = new FieldKey(spec.classDesc, FIELD_ON_BACK_FN, DESC_INT_PREDICATE);
        FieldKey fSwipeBack = new FieldKey(spec.classDesc, FIELD_SWIPE_BACK_FN, DESC_PREDICATE);
        FieldKey fOnResume = new FieldKey(spec.classDesc, FIELD_ON_RESUME_FN, DESC_RUNNABLE);
        FieldKey fOnDestroy = new FieldKey(spec.classDesc, FIELD_ON_DESTROY_FN, DESC_RUNNABLE);
        List<FieldKey> instanceFields = Arrays.asList(fCreateView, fOnBack, fSwipeBack, fOnResume, fOnDestroy);
        fields.addAll(instanceFields);

        // Protos & external methods used in instructions
        ProtoKey pInit = new ProtoKey("V", DESC_BUNDLE);
        ProtoKey pCreateView = new ProtoKey(DESC_VIEW, DESC_CONTEXT);
        ProtoKey pFnApply = new ProtoKey(DESC_OBJECT, DESC_OBJECT);
        ProtoKey pBoolGet = new ProtoKey("Z");
        ProtoKey pIntPredTest = new ProtoKey("Z", "I");
        ProtoKey pPredTest = new ProtoKey("Z", DESC_OBJECT);
        ProtoKey pVoid = new ProtoKey("V");
        ProtoKey pBackBool = new ProtoKey("Z", "Z");
        ProtoKey pSwipe = new ProtoKey("Z", DESC_MOTION_EVENT);
        ProtoKey pCreateAb = spec.actionBarDesc != null ? new ProtoKey(spec.actionBarDesc, DESC_CONTEXT) : null;

        MethodKey mSuperInit = new MethodKey(spec.superDesc, "<init>", pInit);
        MethodKey mHostInit = new MethodKey(spec.classDesc, "<init>", pInit);
        MethodKey mFnApply = new MethodKey(DESC_FUNCTION, "apply", pFnApply);
        MethodKey mIntPredTest = new MethodKey(DESC_INT_PREDICATE, "test", pIntPredTest);
        MethodKey mPredTest = new MethodKey(DESC_PREDICATE, "test", pPredTest);
        MethodKey mRun = new MethodKey(DESC_RUNNABLE, "run", pVoid);

        methods.add(mSuperInit);
        methods.add(mHostInit);
        methods.add(mFnApply);

        types.add(spec.classDesc);
        types.add(spec.superDesc);
        types.add(DESC_VIEW);

        if (spec.onBackPressedMethod != null) methods.add(mIntPredTest);
        if (spec.isSwipeBackEnabledMethod != null) methods.add(mPredTest);
        if (spec.onResumeMethod != null || spec.onFragmentDestroyMethod != null) methods.add(mRun);

        // Virtual methods on host class (+ super references where invoked)
        MethodKey mHostCreateView = new MethodKey(spec.classDesc, spec.createViewMethod, pCreateView);
        methods.add(mHostCreateView);

        MethodKey mHostCreateAb = null;
        if (spec.createActionBarMethod != null && spec.actionBarDesc != null) {
            mHostCreateAb = new MethodKey(spec.classDesc, spec.createActionBarMethod, pCreateAb);
            methods.add(mHostCreateAb);
        }

        MethodKey mHostBack = null;
        if (spec.onBackPressedMethod != null) {
            mHostBack = new MethodKey(spec.classDesc, spec.onBackPressedMethod, pBackBool);
            methods.add(mHostBack);
        }

        MethodKey mHostSwipe = null;
        if (spec.isSwipeBackEnabledMethod != null) {
            mHostSwipe = new MethodKey(spec.classDesc, spec.isSwipeBackEnabledMethod, pSwipe);
            methods.add(mHostSwipe);
        }

        MethodKey mSuperResume = null;
        MethodKey mHostResume = null;
        if (spec.onResumeMethod != null) {
            mSuperResume = new MethodKey(spec.superDesc, spec.onResumeMethod, pVoid);
            mHostResume = new MethodKey(spec.classDesc, spec.onResumeMethod, pVoid);
            methods.add(mSuperResume);
            methods.add(mHostResume);
        }

        MethodKey mSuperDestroy = null;
        MethodKey mHostDestroy = null;
        if (spec.onFragmentDestroyMethod != null) {
            mSuperDestroy = new MethodKey(spec.superDesc, spec.onFragmentDestroyMethod, pVoid);
            mHostDestroy = new MethodKey(spec.classDesc, spec.onFragmentDestroyMethod, pVoid);
            methods.add(mSuperDestroy);
            methods.add(mHostDestroy);
        }

        MethodKey mHostEdgeToEdge = null;
        if (spec.isSupportEdgeToEdgeMethod != null) {
            mHostEdgeToEdge = new MethodKey(spec.classDesc, spec.isSupportEdgeToEdgeMethod, pBoolGet);
            methods.add(mHostEdgeToEdge);
        }

        MethodKey mHostDrawEdgeNavBar = null;
        if (spec.drawEdgeNavigationBarMethod != null
                && !spec.drawEdgeNavigationBarMethod.equals(spec.isSupportEdgeToEdgeMethod)) {
            mHostDrawEdgeNavBar = new MethodKey(spec.classDesc, spec.drawEdgeNavigationBarMethod, pBoolGet);
            methods.add(mHostDrawEdgeNavBar);
        }

        // Collect all referenced protos, types, strings
        for (FieldKey fk : fields) {
            types.add(fk.owner);
            types.add(fk.type);
            strings.add(fk.name);
        }
        for (MethodKey mk : methods) {
            types.add(mk.owner);
            strings.add(mk.name);
            protos.add(mk.proto);
        }
        for (ProtoKey pk : protos) {
            strings.add(pk.shorty);
            types.add(pk.ret);
            types.addAll(Arrays.asList(pk.params));
        }
        strings.addAll(types);

        // 1. Sort string_ids by MUTF-8 unsigned bytes
        List<String> sortedStrings = new ArrayList<>(strings);
        Map<String, byte[]> mutf8Map = new HashMap<>(sortedStrings.size() * 2);
        for (String s : sortedStrings) {
            mutf8Map.put(s, encodeMutf8(s));
        }
        sortedStrings.sort((a, b) -> compareUnsignedBytes(mutf8Map.get(a), mutf8Map.get(b)));
        Map<String, Integer> strIdx = indexMap(sortedStrings);

        // 2. Sort type_ids by descriptor string index
        List<String> sortedTypes = new ArrayList<>(types);
        sortedTypes.sort(Comparator.comparingInt(strIdx::get));
        Map<String, Integer> typeIdx = indexMap(sortedTypes);

        // 3. Sort proto_ids by (return_type_idx, param type_idx lexicographical)
        List<ProtoKey> sortedProtos = new ArrayList<>(protos);
        sortedProtos.sort((a, b) -> {
            int cmp = Integer.compare(typeIdx.get(a.ret), typeIdx.get(b.ret));
            if (cmp != 0) return cmp;
            int min = Math.min(a.params.length, b.params.length);
            for (int i = 0; i < min; i++) {
                cmp = Integer.compare(typeIdx.get(a.params[i]), typeIdx.get(b.params[i]));
                if (cmp != 0) return cmp;
            }
            return Integer.compare(a.params.length, b.params.length);
        });
        Map<ProtoKey, Integer> protoIdx = indexMap(sortedProtos);

        // 4. Sort field_ids by (class_idx, name_idx, type_idx)
        List<FieldKey> sortedFields = new ArrayList<>(fields);
        sortedFields.sort((a, b) -> {
            int cmp = Integer.compare(typeIdx.get(a.owner), typeIdx.get(b.owner));
            if (cmp != 0) return cmp;
            cmp = Integer.compare(strIdx.get(a.name), strIdx.get(b.name));
            if (cmp != 0) return cmp;
            return Integer.compare(typeIdx.get(a.type), typeIdx.get(b.type));
        });
        Map<FieldKey, Integer> fieldIdx = indexMap(sortedFields);

        // 5. Sort method_ids by (class_idx, name_idx, proto_idx)
        List<MethodKey> sortedMethods = new ArrayList<>(methods);
        sortedMethods.sort((a, b) -> {
            int cmp = Integer.compare(typeIdx.get(a.owner), typeIdx.get(b.owner));
            if (cmp != 0) return cmp;
            cmp = Integer.compare(strIdx.get(a.name), strIdx.get(b.name));
            if (cmp != 0) return cmp;
            return Integer.compare(protoIdx.get(a.proto), protoIdx.get(b.proto));
        });
        Map<MethodKey, Integer> methodIdx = indexMap(sortedMethods);

        // Build method bytecode specs
        List<EncodedMethodSpec> directMethods = new ArrayList<>();
        directMethods.add(new EncodedMethodSpec(
                mHostInit,
                ACC_PUBLIC | ACC_CONSTRUCTOR,
                new CodeSpec(2, 2, 2, new short[]{
                        0x2070,
                        (short) methodIdx.get(mSuperInit).intValue(),
                        0x0010,
                        0x000e
                })));

        List<EncodedMethodSpec> virtualMethods = new ArrayList<>();
        virtualMethods.add(new EncodedMethodSpec(
                mHostCreateView,
                ACC_PUBLIC,
                new CodeSpec(3, 2, 2, new short[]{
                        0x1054, (short) fieldIdx.get(fCreateView).intValue(),
                        0x0038, 0x0009,
                        0x2072, (short) methodIdx.get(mFnApply).intValue(), 0x0020,
                        0x000c,
                        0x001f, (short) typeIdx.get(DESC_VIEW).intValue(),
                        0x0011,
                        0x0012,
                        0x0011
                })));

        if (mHostCreateAb != null) {
            virtualMethods.add(new EncodedMethodSpec(
                    mHostCreateAb,
                    ACC_PUBLIC,
                    new CodeSpec(3, 2, 0, new short[]{0x0012, 0x0011})));
        }
        if (mHostBack != null) {
            virtualMethods.add(new EncodedMethodSpec(
                    mHostBack,
                    ACC_PUBLIC,
                    new CodeSpec(3, 2, 2, new short[]{
                            0x1054, (short) fieldIdx.get(fOnBack).intValue(),
                            0x0038, 0x0007,
                            0x2072, (short) methodIdx.get(mIntPredTest).intValue(), 0x0020,
                            0x000a,
                            0x000f,
                            0x1012,
                            0x000f
                    })));
        }
        if (mHostSwipe != null) {
            virtualMethods.add(new EncodedMethodSpec(
                    mHostSwipe,
                    ACC_PUBLIC,
                    new CodeSpec(3, 2, 2, new short[]{
                            0x1054, (short) fieldIdx.get(fSwipeBack).intValue(),
                            0x0038, 0x0007,
                            0x2072, (short) methodIdx.get(mPredTest).intValue(), 0x0020,
                            0x000a,
                            0x000f,
                            0x1012,
                            0x000f
                    })));
        }
        if (mHostResume != null) {
            virtualMethods.add(buildSuperAndRunnableCode(mHostResume, methodIdx.get(mSuperResume), fieldIdx.get(fOnResume), methodIdx.get(mRun)));
        }
        if (mHostDestroy != null) {
            virtualMethods.add(buildSuperAndRunnableCode(mHostDestroy, methodIdx.get(mSuperDestroy), fieldIdx.get(fOnDestroy), methodIdx.get(mRun)));
        }
        if (mHostEdgeToEdge != null) {
            // return true
            virtualMethods.add(new EncodedMethodSpec(
                    mHostEdgeToEdge,
                    ACC_PUBLIC,
                    new CodeSpec(2, 1, 0, new short[]{0x1012, 0x000f})));
        }
        if (mHostDrawEdgeNavBar != null) {
            // return false
            virtualMethods.add(new EncodedMethodSpec(
                    mHostDrawEdgeNavBar,
                    ACC_PUBLIC,
                    new CodeSpec(2, 1, 0, new short[]{0x0012, 0x000f})));
        }

        List<FieldKey> sortedInstanceFields = new ArrayList<>(instanceFields);
        sortedInstanceFields.sort(Comparator.comparingInt(fieldIdx::get));
        directMethods.sort(Comparator.comparingInt(m -> methodIdx.get(m.key)));
        virtualMethods.sort(Comparator.comparingInt(m -> methodIdx.get(m.key)));

        // Compute table offsets
        int headerSize = 0x70;
        int stringIdsOff = headerSize;
        int typeIdsOff = stringIdsOff + sortedStrings.size() * 4;
        int protoIdsOff = typeIdsOff + sortedTypes.size() * 4;
        int fieldIdsOff = protoIdsOff + sortedProtos.size() * 12;
        int methodIdsOff = fieldIdsOff + sortedFields.size() * 8;
        int classDefsOff = methodIdsOff + sortedMethods.size() * 8;
        int dataOff = classDefsOff + 32;

        // Build data section
        ByteArrayOutputStream dataOut = new ByteArrayOutputStream();
        int[] stringDataOffs = new int[sortedStrings.size()];
        for (int i = 0; i < sortedStrings.size(); i++) {
            stringDataOffs[i] = dataOff + dataOut.size();
            String s = sortedStrings.get(i);
            writeUleb128(dataOut, s.length());
            byte[] utf = mutf8Map.get(s);
            dataOut.write(utf, 0, utf.length);
            dataOut.write(0);
        }

        align4(dataOut);
        int typeListCount = 0;
        int firstTypeListOff = dataOff + dataOut.size();
        int[] protoParamOffs = new int[sortedProtos.size()];
        for (int i = 0; i < sortedProtos.size(); i++) {
            ProtoKey pk = sortedProtos.get(i);
            if (pk.params.length == 0) {
                protoParamOffs[i] = 0;
            } else {
                align4(dataOut);
                protoParamOffs[i] = dataOff + dataOut.size();
                typeListCount++;
                writeInt(dataOut, pk.params.length);
                for (String p : pk.params) {
                    writeShort(dataOut, typeIdx.get(p));
                }
            }
        }
        if (typeListCount == 0) firstTypeListOff = 0;

        align4(dataOut);
        int firstCodeOff = dataOff + dataOut.size();
        List<EncodedMethodSpec> allMethods = new ArrayList<>(directMethods.size() + virtualMethods.size());
        allMethods.addAll(directMethods);
        allMethods.addAll(virtualMethods);
        for (EncodedMethodSpec em : allMethods) {
            align4(dataOut);
            em.code.offset = dataOff + dataOut.size();
            writeShort(dataOut, em.code.regs);
            writeShort(dataOut, em.code.ins);
            writeShort(dataOut, em.code.outs);
            writeShort(dataOut, 0); // tries_size
            writeInt(dataOut, 0); // debug_info_off
            writeInt(dataOut, em.code.insns.length);
            for (short insn : em.code.insns) {
                writeShort(dataOut, insn & 0xFFFF);
            }
        }

        int classDataOff = dataOff + dataOut.size();
        writeUleb128(dataOut, 0); // static_fields_size
        writeUleb128(dataOut, sortedInstanceFields.size());
        writeUleb128(dataOut, directMethods.size());
        writeUleb128(dataOut, virtualMethods.size());

        int prevField = 0;
        for (FieldKey fk : sortedInstanceFields) {
            int idx = fieldIdx.get(fk);
            writeUleb128(dataOut, idx - prevField);
            writeUleb128(dataOut, ACC_PUBLIC);
            prevField = idx;
        }
        writeEncodedMethods(dataOut, directMethods, methodIdx);
        writeEncodedMethods(dataOut, virtualMethods, methodIdx);

        align4(dataOut);
        int mapOff = dataOff + dataOut.size();
        List<int[]> mapItems = new ArrayList<>();
        mapItems.add(new int[]{0x0000, 1, 0});
        mapItems.add(new int[]{0x0001, sortedStrings.size(), stringIdsOff});
        mapItems.add(new int[]{0x0002, sortedTypes.size(), typeIdsOff});
        mapItems.add(new int[]{0x0003, sortedProtos.size(), protoIdsOff});
        mapItems.add(new int[]{0x0004, sortedFields.size(), fieldIdsOff});
        mapItems.add(new int[]{0x0005, sortedMethods.size(), methodIdsOff});
        mapItems.add(new int[]{0x0006, 1, classDefsOff});
        mapItems.add(new int[]{0x2002, sortedStrings.size(), stringDataOffs[0]});
        if (typeListCount > 0) mapItems.add(new int[]{0x1001, typeListCount, firstTypeListOff});
        mapItems.add(new int[]{0x2001, allMethods.size(), firstCodeOff});
        mapItems.add(new int[]{0x2000, 1, classDataOff});
        mapItems.add(new int[]{0x1000, 1, mapOff});

        writeInt(dataOut, mapItems.size());
        for (int[] item : mapItems) {
            writeShort(dataOut, item[0]);
            writeShort(dataOut, 0);
            writeInt(dataOut, item[1]);
            writeInt(dataOut, item[2]);
        }

        byte[] dataBytes = dataOut.toByteArray();
        int fileSize = dataOff + dataBytes.length;

        ByteArrayOutputStream dexOut = new ByteArrayOutputStream(fileSize);
        // Header (112 bytes)
        dexOut.write(new byte[]{'d', 'e', 'x', '\n', '0', '3', '5', 0}, 0, 8);
        writeInt(dexOut, 0); // checksum placeholder
        dexOut.write(new byte[20], 0, 20); // SHA-1 placeholder
        writeInt(dexOut, fileSize);
        writeInt(dexOut, headerSize);
        writeInt(dexOut, 0x12345678);
        writeInt(dexOut, 0); // link_size
        writeInt(dexOut, 0); // link_off
        writeInt(dexOut, mapOff);
        writeInt(dexOut, sortedStrings.size());
        writeInt(dexOut, stringIdsOff);
        writeInt(dexOut, sortedTypes.size());
        writeInt(dexOut, typeIdsOff);
        writeInt(dexOut, sortedProtos.size());
        writeInt(dexOut, protoIdsOff);
        writeInt(dexOut, sortedFields.size());
        writeInt(dexOut, fieldIdsOff);
        writeInt(dexOut, sortedMethods.size());
        writeInt(dexOut, methodIdsOff);
        writeInt(dexOut, 1); // class_defs_size
        writeInt(dexOut, classDefsOff);
        writeInt(dexOut, dataBytes.length);
        writeInt(dexOut, dataOff);

        // string_ids
        for (int off : stringDataOffs) {
            writeInt(dexOut, off);
        }
        // type_ids
        for (String t : sortedTypes) {
            writeInt(dexOut, strIdx.get(t));
        }
        // proto_ids
        for (int i = 0; i < sortedProtos.size(); i++) {
            ProtoKey pk = sortedProtos.get(i);
            writeInt(dexOut, strIdx.get(pk.shorty));
            writeInt(dexOut, typeIdx.get(pk.ret));
            writeInt(dexOut, protoParamOffs[i]);
        }
        // field_ids
        for (FieldKey fk : sortedFields) {
            writeShort(dexOut, typeIdx.get(fk.owner));
            writeShort(dexOut, typeIdx.get(fk.type));
            writeInt(dexOut, strIdx.get(fk.name));
        }
        // method_ids
        for (MethodKey mk : sortedMethods) {
            writeShort(dexOut, typeIdx.get(mk.owner));
            writeShort(dexOut, protoIdx.get(mk.proto));
            writeInt(dexOut, strIdx.get(mk.name));
        }
        // class_defs (1 entry)
        writeInt(dexOut, typeIdx.get(spec.classDesc));
        writeInt(dexOut, ACC_PUBLIC | ACC_FINAL);
        writeInt(dexOut, typeIdx.get(spec.superDesc));
        writeInt(dexOut, 0); // interfaces_off
        writeInt(dexOut, -1); // source_file_idx = NO_INDEX
        writeInt(dexOut, 0); // annotations_off
        writeInt(dexOut, classDataOff);
        writeInt(dexOut, 0); // static_values_off

        // data section
        dexOut.write(dataBytes, 0, dataBytes.length);

        byte[] result = dexOut.toByteArray();
        stampChecksums(result);
        return result;
    }

    private static EncodedMethodSpec buildSuperAndRunnableCode(
            MethodKey hostMethod, int superMethodIdx, int runnableFieldIdx, int runMethodIdx) {
        return new EncodedMethodSpec(
                hostMethod,
                ACC_PUBLIC,
                new CodeSpec(2, 1, 1, new short[]{
                        0x106f, (short) superMethodIdx, 0x0001,
                        0x1054, (short) runnableFieldIdx,
                        0x0038, 0x0005,
                        0x1072, (short) runMethodIdx, 0x0000,
                        0x000e
                }));
    }

    private static void writeEncodedMethods(
            ByteArrayOutputStream out, List<EncodedMethodSpec> list, Map<MethodKey, Integer> methodIdx) {
        int prev = 0;
        for (EncodedMethodSpec em : list) {
            int idx = methodIdx.get(em.key);
            writeUleb128(out, idx - prev);
            writeUleb128(out, em.accessFlags);
            writeUleb128(out, em.code.offset);
            prev = idx;
        }
    }

    private static void stampChecksums(byte[] dex) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            sha1.update(dex, 32, dex.length - 32);
            byte[] digest = sha1.digest();
            System.arraycopy(digest, 0, dex, 12, 20);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-1 unavailable", e);
        }
        Adler32 adler = new Adler32();
        adler.update(dex, 12, dex.length - 12);
        int sum = (int) adler.getValue();
        dex[8] = (byte) (sum & 0xFF);
        dex[9] = (byte) ((sum >>> 8) & 0xFF);
        dex[10] = (byte) ((sum >>> 16) & 0xFF);
        dex[11] = (byte) ((sum >>> 24) & 0xFF);
    }

    private static <T> Map<T, Integer> indexMap(List<T> items) {
        Map<T, Integer> map = new HashMap<>(items.size() * 2);
        for (int i = 0; i < items.size(); i++) {
            map.put(items.get(i), i);
        }
        return map;
    }

    private static byte[] encodeMutf8(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != 0 && c < 0x80) {
                out.write(c);
            } else if (c < 0x800) {
                out.write(0xC0 | ((c >> 6) & 0x1F));
                out.write(0x80 | (c & 0x3F));
            } else {
                out.write(0xE0 | ((c >> 12) & 0x0F));
                out.write(0x80 | ((c >> 6) & 0x3F));
                out.write(0x80 | (c & 0x3F));
            }
        }
        return out.toByteArray();
    }

    private static int compareUnsignedBytes(byte[] a, byte[] b) {
        int min = Math.min(a.length, b.length);
        for (int i = 0; i < min; i++) {
            int cmp = Integer.compare(a[i] & 0xFF, b[i] & 0xFF);
            if (cmp != 0) return cmp;
        }
        return Integer.compare(a.length, b.length);
    }

    private static void align4(ByteArrayOutputStream out) {
        while ((out.size() & 3) != 0) {
            out.write(0);
        }
    }

    private static void writeUleb128(ByteArrayOutputStream out, int value) {
        int v = value;
        while ((v & ~0x7F) != 0) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v & 0x7F);
    }

    private static void writeShort(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >>> 8) & 0xFF);
    }

    private static void writeInt(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >>> 8) & 0xFF);
        out.write((v >>> 16) & 0xFF);
        out.write((v >>> 24) & 0xFF);
    }
}
