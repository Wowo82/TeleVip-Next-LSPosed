package com.magiii.televipnext.obfuscate.auto;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class DexScanner {

    public static final class FieldInfo {
        public final boolean isStatic;
        public final String name;
        public final String typeDesc;
        public final String ownerDesc;

        public FieldInfo(boolean isStatic, String name, String typeDesc) {
            this(isStatic, name, typeDesc, null);
        }

        public FieldInfo(boolean isStatic, String name, String typeDesc, String ownerDesc) {
            this.isStatic = isStatic;
            this.name = name;
            this.typeDesc = typeDesc;
            this.ownerDesc = ownerDesc;
        }
    }

    public static final class MethodRef {
        public final String ownerDesc;
        public final String name;
        public final String[] paramDescs;
        public final String returnDesc;

        public MethodRef(String ownerDesc, String name, String[] paramDescs, String returnDesc) {
            this.ownerDesc = ownerDesc;
            this.name = name;
            this.paramDescs = paramDescs;
            this.returnDesc = returnDesc;
        }
    }

    public static final class TlSwitchInfo {
        public final String discriminatorField;
        public final Map<Integer, Integer> ctorToDisc;

        public TlSwitchInfo(String discriminatorField, Map<Integer, Integer> ctorToDisc) {
            this.discriminatorField = discriminatorField;
            this.ctorToDisc = ctorToDisc;
        }
    }

    public static boolean isLikelyTlConstructorConst(int c) {
        if (c >= -0xFFFF && c <= 0xFFFF) return false;
        int bits = Integer.bitCount(c);
        return bits > 1 && bits < 31;
    }

    public static final class MethodInfo {
        public final boolean isStatic;
        public final String name;
        public final String[] paramDescs;
        public final String returnDesc;
        public final int codeOff;
        public final DexPart dex;

        public MethodInfo(DexPart dex, boolean isStatic, String name, String[] paramDescs, String returnDesc, int codeOff) {
            this.dex = dex;
            this.isStatic = isStatic;
            this.name = name;
            this.paramDescs = paramDescs;
            this.returnDesc = returnDesc;
            this.codeOff = codeOff;
        }

        public int getInsnsSize() {
            return validInsnsSize(dex, codeOff);
        }

        public boolean readsFieldNamed(String fieldName) {
            if (fieldName == null) return false;
            int insnsSize = validInsnsSize(dex, codeOff);
            if (insnsSize == 0) return false;
            int insnsOff = codeOff + 16;
            int k = 0;
            while (k < insnsSize) {
                int op = dex.buf.getShort(insnsOff + k * 2) & 0xFF;
                if (((op >= 0x52 && op <= 0x58) || (op >= 0x60 && op <= 0x66)) && k + 1 < insnsSize) {
                    int fIdx = dex.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
                    if (fIdx < dex.fieldSz) {
                        int nIdx = dex.buf.getInt(dex.fieldOff + fIdx * 8 + 4);
                        if (fieldName.equals(dex.getString(nIdx))) return true;
                    }
                }
                k += insnWidth(dex.buf, insnsOff, k, insnsSize);
            }
            return false;
        }

        public boolean checksInstanceOf(String typeDesc) {
            if (typeDesc == null) return false;
            int insnsSize = validInsnsSize(dex, codeOff);
            if (insnsSize == 0) return false;
            int insnsOff = codeOff + 16;
            int k = 0;
            while (k < insnsSize) {
                int op = dex.buf.getShort(insnsOff + k * 2) & 0xFF;
                if (op == 0x20 && k + 1 < insnsSize) {
                    int tIdx = dex.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
                    if (typeDesc.equals(dex.getType(tIdx))) return true;
                }
                k += insnWidth(dex.buf, insnsOff, k, insnsSize);
            }
            return false;
        }

        public boolean containsConstInt(int target) {
            int insnsSize = validInsnsSize(dex, codeOff);
            if (insnsSize == 0) return false;
            int insnsOff = codeOff + 16;
            int k = 0;
            while (k < insnsSize) {
                int unit = dex.buf.getShort(insnsOff + k * 2) & 0xFFFF;
                int op = unit & 0xFF;
                if (matchesConstIntAt(dex, insnsOff, k, insnsSize, unit, op, target)) {
                    return true;
                }
                k += insnWidth(dex.buf, insnsOff, k, insnsSize);
            }
            return false;
        }

        public Integer getFirstConstInt() {
            int insnsSize = validInsnsSize(dex, codeOff);
            if (insnsSize == 0) return null;
            int insnsOff = codeOff + 16;
            int k = 0;
            while (k < insnsSize) {
                int unit = dex.buf.getShort(insnsOff + k * 2) & 0xFFFF;
                int op = unit & 0xFF;
                if (op == 0x12) {
                    int val = (unit >> 12) & 0xF;
                    if (val >= 8) val -= 16;
                    return val;
                } else if (op == 0x13 && k + 1 < insnsSize) {
                    return (int) dex.buf.getShort(insnsOff + (k + 1) * 2);
                }
                k += insnWidth(dex.buf, insnsOff, k, insnsSize);
            }
            return null;
        }

        public boolean usesString(String target) {
            if (codeOff == 0 || target == null) return false;
            int idx = dex.findStringIndex(target);
            return idx >= 0 && dex.methodUsesString(codeOff, idx);
        }

        public int countDistinctTlConstructors() {
            int insnsSize = validInsnsSize(dex, codeOff);
            if (insnsSize == 0) return 0;
            int insnsOff = codeOff + 16;
            Set<Integer> ctors = new HashSet<>();
            int k = 0;
            while (k < insnsSize) {
                int unit = dex.buf.getShort(insnsOff + k * 2) & 0xFFFF;
                int op = unit & 0xFF;
                if (op == 0x14 && k + 2 < insnsSize) {
                    int val = dex.buf.getInt(insnsOff + (k + 1) * 2);
                    if (isLikelyTlConstructorConst(val)) ctors.add(val);
                } else if (op == 0x15 && k + 1 < insnsSize) {
                    int val = (dex.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF) << 16;
                    if (isLikelyTlConstructorConst(val)) ctors.add(val);
                }
                k += insnWidth(dex.buf, insnsOff, k, insnsSize);
            }
            return ctors.size();
        }

        public TlSwitchInfo extractTlSwitchInfo() {
            int insnsSize = validInsnsSize(dex, codeOff);
            if (insnsSize == 0) return null;
            int insnsOff = codeOff + 16;
            Map<Integer, String> regToField = new HashMap<>();
            int k = 0;
            while (k < insnsSize) {
                int unit = dex.buf.getShort(insnsOff + k * 2) & 0xFFFF;
                int op = unit & 0xFF;
                if ((op == 0x52 || op == 0x56) && k + 1 < insnsSize) { // iget / iget-byte
                    int dstReg = (unit >> 8) & 0xF;
                    int fIdx = dex.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
                    if (fIdx < dex.fieldSz) {
                        int nIdx = dex.buf.getInt(dex.fieldOff + fIdx * 8 + 4);
                        String fName = dex.getString(nIdx);
                        if (fName != null) regToField.put(dstReg, fName);
                    }
                } else if (op == 0x01) { // move vA, vB
                    String fName = regToField.get((unit >> 12) & 0xF);
                    int dst = (unit >> 8) & 0xF;
                    if (fName != null) regToField.put(dst, fName);
                    else regToField.remove(dst);
                } else if ((op >= 0x0a && op <= 0x0c) || (op >= 0x13 && op <= 0x19)) {
                    regToField.remove((unit >> 8) & 0xFF);
                } else if (op == 0x12 || (op >= 0x53 && op <= 0x58 && op != 0x56)) {
                    regToField.remove((unit >> 8) & 0xF);
                } else if (op == 0x2b && k + 2 < insnsSize) { // packed-switch
                    TlSwitchInfo info = parsePackedSwitch(dex, insnsOff, insnsSize, k, regToField.get((unit >> 8) & 0xFF));
                    if (info != null) return info;
                } else if (op == 0x2c && k + 2 < insnsSize) { // sparse-switch
                    TlSwitchInfo info = parseSparseSwitch(dex, insnsOff, insnsSize, k, regToField.get((unit >> 8) & 0xFF));
                    if (info != null) return info;
                } else if ((op == 0x38 || op == 0x39) && k + 1 < insnsSize) { // if-eqz / if-nez
                    TlSwitchInfo info = parseBinaryBranch(dex, insnsOff, insnsSize, k, op, regToField.get((unit >> 8) & 0xFF));
                    if (info != null) return info;
                }
                k += insnWidth(dex.buf, insnsOff, k, insnsSize);
            }
            return null;
        }
    }

    private static TlSwitchInfo parsePackedSwitch(
            DexPart dex, int insnsOff, int insnsSize, int switchPos, String discField) {
        if (discField == null) return null;
        int payPos = switchPos + dex.buf.getInt(insnsOff + (switchPos + 1) * 2);
        if (payPos < 0 || payPos + 3 >= insnsSize
                || (dex.buf.getShort(insnsOff + payPos * 2) & 0xFFFF) != 0x0100) {
            return null;
        }
        int size = dex.buf.getShort(insnsOff + (payPos + 1) * 2) & 0xFFFF;
        int firstKey = dex.buf.getInt(insnsOff + (payPos + 2) * 2);
        Map<Integer, Integer> map = new HashMap<>();
        for (int i = 0; i < size && payPos + 4 + i * 2 + 1 < insnsSize; i++) {
            int targetPos = switchPos + dex.buf.getInt(insnsOff + (payPos + 4 + i * 2) * 2);
            Integer ctor = findFirstTlCtorFrom(dex, insnsOff, insnsSize, targetPos);
            if (ctor != null) map.put(ctor, firstKey + i);
        }
        if (firstKey == 0) {
            Integer defCtor = findFirstTlCtorFrom(dex, insnsOff, insnsSize, switchPos + 3);
            if (defCtor != null && !map.containsKey(defCtor)) map.put(defCtor, size);
        }
        return map.isEmpty() ? null : new TlSwitchInfo(discField, map);
    }

    private static TlSwitchInfo parseSparseSwitch(
            DexPart dex, int insnsOff, int insnsSize, int switchPos, String discField) {
        if (discField == null) return null;
        int payPos = switchPos + dex.buf.getInt(insnsOff + (switchPos + 1) * 2);
        if (payPos < 0 || payPos + 1 >= insnsSize
                || (dex.buf.getShort(insnsOff + payPos * 2) & 0xFFFF) != 0x0200) {
            return null;
        }
        int size = dex.buf.getShort(insnsOff + (payPos + 1) * 2) & 0xFFFF;
        Map<Integer, Integer> map = new HashMap<>();
        for (int i = 0; i < size && payPos + 2 + size * 2 + i * 2 + 1 < insnsSize; i++) {
            int key = dex.buf.getInt(insnsOff + (payPos + 2 + i * 2) * 2);
            int targetPos = switchPos + dex.buf.getInt(insnsOff + (payPos + 2 + size * 2 + i * 2) * 2);
            Integer ctor = findFirstTlCtorFrom(dex, insnsOff, insnsSize, targetPos);
            if (ctor != null) map.put(ctor, key);
        }
        return map.isEmpty() ? null : new TlSwitchInfo(discField, map);
    }

    private static TlSwitchInfo parseBinaryBranch(
            DexPart dex, int insnsOff, int insnsSize, int branchPos, int op, String discField) {
        if (discField == null) return null;
        int branchTarget = branchPos + dex.buf.getShort(insnsOff + (branchPos + 1) * 2);
        int fallthrough = branchPos + 2;
        int zeroTarget = (op == 0x38) ? branchTarget : fallthrough;
        int nonZeroTarget = (op == 0x38) ? fallthrough : branchTarget;
        Integer zeroCtor = findFirstTlCtorFrom(dex, insnsOff, insnsSize, zeroTarget);
        Integer nonZeroCtor = findFirstTlCtorFrom(dex, insnsOff, insnsSize, nonZeroTarget);
        if (zeroCtor == null || nonZeroCtor == null || zeroCtor.equals(nonZeroCtor)) return null;
        Map<Integer, Integer> map = new HashMap<>();
        map.put(zeroCtor, 0);
        map.put(nonZeroCtor, 1);
        return new TlSwitchInfo(discField, map);
    }

    private static Integer findFirstTlCtorFrom(DexPart dex, int insnsOff, int insnsSize, int startPos) {
        int pos = startPos;
        Set<Integer> visited = new HashSet<>();
        for (int step = 0; step < 12 && pos >= 0 && pos < insnsSize; step++) {
            if (!visited.add(pos)) break;
            int unit = dex.buf.getShort(insnsOff + pos * 2) & 0xFFFF;
            int op = unit & 0xFF;
            if (op == 0x14 && pos + 2 < insnsSize) {
                int val = dex.buf.getInt(insnsOff + (pos + 1) * 2);
                if (isLikelyTlConstructorConst(val)) return val;
            } else if (op == 0x15 && pos + 1 < insnsSize) {
                int val = (dex.buf.getShort(insnsOff + (pos + 1) * 2) & 0xFFFF) << 16;
                if (isLikelyTlConstructorConst(val)) return val;
            } else if (op == 0x28) {
                int off = (byte) (unit >> 8);
                if (off == 0) break;
                pos += off;
                continue;
            } else if (op == 0x29 && pos + 1 < insnsSize) {
                int off = dex.buf.getShort(insnsOff + (pos + 1) * 2);
                if (off == 0) break;
                pos += off;
                continue;
            } else if (op == 0x2a && pos + 2 < insnsSize) {
                int off = dex.buf.getInt(insnsOff + (pos + 1) * 2);
                if (off == 0) break;
                pos += off;
                continue;
            } else if (op == 0x0e || op == 0x0f || op == 0x10 || op == 0x11 || op == 0x27) {
                break;
            }
            pos += insnWidth(dex.buf, insnsOff, pos, insnsSize);
        }
        return null;
    }

    public static final class DexPart {
        final byte[] data;
        final ByteBuffer buf;
        final int strSz, strOff;
        final int typeSz, typeOff;
        final int protoSz, protoOff;
        final int fieldSz, fieldOff;
        final int methSz, methOff;
        final int clsSz, clsOff;
        final Map<Integer, String> strCache = new HashMap<>();
        final Map<String, Integer> classDefMap = new HashMap<>();

        DexPart(byte[] data) {
            this.data = data;
            this.buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            this.strSz = buf.getInt(56);
            this.strOff = buf.getInt(60);
            this.typeSz = buf.getInt(64);
            this.typeOff = buf.getInt(68);
            this.protoSz = buf.getInt(72);
            this.protoOff = buf.getInt(76);
            this.fieldSz = buf.getInt(80);
            this.fieldOff = buf.getInt(84);
            this.methSz = buf.getInt(88);
            this.methOff = buf.getInt(92);
            this.clsSz = buf.getInt(96);
            this.clsOff = buf.getInt(100);

            for (int i = 0; i < clsSz; i++) {
                int cIdx = buf.getInt(clsOff + i * 32);
                String desc = getType(cIdx);
                classDefMap.put(desc, i);
            }
        }

        String getString(int idx) {
            if (idx < 0 || idx >= strSz) return null;
            String cached = strCache.get(idx);
            if (cached != null) return cached;
            int off = buf.getInt(strOff + idx * 4);
            int[] pos = new int[]{off};
            int utf16Len = readUleb128(data, pos);
            int start = pos[0];
            String s = decodeMutf8(data, start, utf16Len);
            strCache.put(idx, s);
            return s;
        }

        private static String decodeMutf8(byte[] data, int start, int utf16Len) {
            char[] out = new char[Math.max(utf16Len, 0)];
            int s = 0;
            int p = start;
            while (p < data.length) {
                int a = data[p++] & 0xFF;
                if (a == 0) break;
                if (s >= out.length) {
                    char[] grown = new char[out.length + 16];
                    System.arraycopy(out, 0, grown, 0, out.length);
                    out = grown;
                }
                if (a < 0x80) {
                    out[s++] = (char) a;
                } else if ((a & 0xE0) == 0xC0) {
                    if (p >= data.length) break;
                    int b = data[p++] & 0xFF;
                    out[s++] = (char) (((a & 0x1F) << 6) | (b & 0x3F));
                } else if ((a & 0xF0) == 0xE0) {
                    if (p + 1 >= data.length) break;
                    int b = data[p++] & 0xFF;
                    int c = data[p++] & 0xFF;
                    out[s++] = (char) (((a & 0x0F) << 12) | ((b & 0x3F) << 6) | (c & 0x3F));
                } else {
                    out[s++] = '\uFFFD';
                }
            }
            return new String(out, 0, s);
        }

        String getType(int idx) {
            if (idx < 0 || idx >= typeSz) return null;
            return getString(buf.getInt(typeOff + idx * 4));
        }

        String getSuper(int clsDefIdx) {
            int supIdx = buf.getInt(clsOff + clsDefIdx * 32 + 8);
            if (supIdx == -1) return null;
            return getType(supIdx);
        }

        int findStringIndex(String target) {
            int lo = 0, hi = strSz - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                String s = getString(mid);
                int cmp = s.compareTo(target);
                if (cmp == 0) return mid;
                if (cmp < 0) lo = mid + 1;
                else hi = mid - 1;
            }
            return -1;
        }

        boolean methodUsesString(int codeOff, int strIdx) {
            if (strIdx < 0) return false;
            int insnsSize = validInsnsSize(this, codeOff);
            if (insnsSize == 0) return false;
            int insnsOff = codeOff + 16;
            int i = 0;
            while (i < insnsSize) {
                int op = buf.getShort(insnsOff + i * 2) & 0xFF;
                if (readConstStringIdx(this, insnsOff, i, insnsSize, op) == strIdx) {
                    return true;
                }
                i += insnWidth(buf, insnsOff, i, insnsSize);
            }
            return false;
        }

        boolean classUsesAllStrings(int clsDefIdx, int[] strIndices) {
            int classDataOff = buf.getInt(clsOff + clsDefIdx * 32 + 24);
            if (classDataOff == 0) return false;
            int[] pos = new int[]{classDataOff};
            int sf = readUleb128(data, pos);
            int inf = readUleb128(data, pos);
            int dm = readUleb128(data, pos);
            int vm = readUleb128(data, pos);
            for (int i = 0; i < sf + inf; i++) {
                readUleb128(data, pos);
                readUleb128(data, pos);
            }
            boolean[] found = new boolean[strIndices.length];
            int remaining = strIndices.length;
            for (int i = 0; i < dm + vm; i++) {
                readUleb128(data, pos);
                readUleb128(data, pos);
                int codeOff = readUleb128(data, pos);
                int insnsSize = validInsnsSize(this, codeOff);
                if (insnsSize > 0) {
                    int insnsOff = codeOff + 16;
                    int k = 0;
                    while (k < insnsSize) {
                        int op = buf.getShort(insnsOff + k * 2) & 0xFF;
                        int idx = readConstStringIdx(this, insnsOff, k, insnsSize, op);
                        if (idx >= 0) {
                            for (int s = 0; s < strIndices.length; s++) {
                                if (!found[s] && idx == strIndices[s]) {
                                    found[s] = true;
                                    if (--remaining == 0) return true;
                                }
                            }
                        }
                        k += insnWidth(buf, insnsOff, k, insnsSize);
                    }
                }
            }
            return false;
        }

        List<FieldInfo> getFields(int clsDefIdx) {
            List<FieldInfo> out = new ArrayList<>();
            int classDataOff = buf.getInt(clsOff + clsDefIdx * 32 + 24);
            if (classDataOff == 0) return out;
            String ownerDesc = getType(buf.getInt(clsOff + clsDefIdx * 32));
            int[] pos = new int[]{classDataOff};
            int sf = readUleb128(data, pos);
            int inf = readUleb128(data, pos);
            readUleb128(data, pos);
            readUleb128(data, pos);

            int idx = 0;
            for (int i = 0; i < sf; i++) {
                idx += readUleb128(data, pos);
                readUleb128(data, pos);
                int tIdx = buf.getShort(fieldOff + idx * 8 + 2) & 0xFFFF;
                int nIdx = buf.getInt(fieldOff + idx * 8 + 4);
                out.add(new FieldInfo(true, getString(nIdx), getType(tIdx), ownerDesc));
            }
            idx = 0;
            for (int i = 0; i < inf; i++) {
                idx += readUleb128(data, pos);
                readUleb128(data, pos);
                int tIdx = buf.getShort(fieldOff + idx * 8 + 2) & 0xFFFF;
                int nIdx = buf.getInt(fieldOff + idx * 8 + 4);
                out.add(new FieldInfo(false, getString(nIdx), getType(tIdx), ownerDesc));
            }
            return out;
        }

        List<MethodInfo> getMethods(int clsDefIdx) {
            List<MethodInfo> out = new ArrayList<>();
            int classDataOff = buf.getInt(clsOff + clsDefIdx * 32 + 24);
            if (classDataOff == 0) return out;
            int[] pos = new int[]{classDataOff};
            int sf = readUleb128(data, pos);
            int inf = readUleb128(data, pos);
            int dm = readUleb128(data, pos);
            int vm = readUleb128(data, pos);
            for (int i = 0; i < sf + inf; i++) {
                readUleb128(data, pos);
                readUleb128(data, pos);
            }
            for (int g = 0; g < 2; g++) {
                int cnt = (g == 0) ? dm : vm;
                int idx = 0;
                for (int i = 0; i < cnt; i++) {
                    idx += readUleb128(data, pos);
                    int acc = readUleb128(data, pos);
                    int codeOff = readUleb128(data, pos);
                    boolean isStatic = (acc & 0x0008) != 0;
                    int pIdx = buf.getShort(methOff + idx * 8 + 2) & 0xFFFF;
                    int nIdx = buf.getInt(methOff + idx * 8 + 4);
                    out.add(new MethodInfo(this, isStatic, getString(nIdx), getProtoParams(pIdx), getProtoReturn(pIdx), codeOff));
                }
            }
            return out;
        }

        String getProtoReturn(int pIdx) {
            return getType(buf.getInt(protoOff + pIdx * 12 + 4));
        }

        String[] getProtoParams(int pIdx) {
            int paramsOff = buf.getInt(protoOff + pIdx * 12 + 8);
            if (paramsOff == 0) return new String[0];
            int pCnt = buf.getInt(paramsOff);
            String[] params = new String[pCnt];
            for (int k = 0; k < pCnt; k++) {
                params[k] = getType(buf.getShort(paramsOff + 4 + k * 2) & 0xFFFF);
            }
            return params;
        }
    }

    private final List<DexPart> parts = new ArrayList<>();

    public DexScanner(String apkPath) throws Exception {
        try (ZipFile zf = new ZipFile(apkPath)) {
            Enumeration<? extends ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                String name = e.getName();
                if (name.startsWith("classes") && name.endsWith(".dex") && !name.contains("/")) {
                    try (InputStream is = zf.getInputStream(e)) {
                        ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.max(e.getSize(), 65536));
                        byte[] tmp = new byte[16384];
                        int r;
                        while ((r = is.read(tmp)) != -1) {
                            bos.write(tmp, 0, r);
                        }
                        parts.add(new DexPart(bos.toByteArray()));
                    }
                }
            }
        }
    }

    public String findClassByStrings(String pkgPrefix, String superDesc, String... requiredStrings) {
        for (DexPart part : parts) {
            int[] sIdx = new int[requiredStrings.length];
            boolean allPresent = true;
            for (int i = 0; i < requiredStrings.length; i++) {
                int idx = part.findStringIndex(requiredStrings[i]);
                if (idx < 0) {
                    allPresent = false;
                    break;
                }
                sIdx[i] = idx;
            }
            if (!allPresent) continue;

            for (Map.Entry<String, Integer> entry : part.classDefMap.entrySet()) {
                String desc = entry.getKey();
                if (pkgPrefix != null && !desc.startsWith(pkgPrefix)) continue;
                int cidx = entry.getValue();
                if (superDesc != null && !superDesc.equals(part.getSuper(cidx))) continue;
                if (part.classUsesAllStrings(cidx, sIdx)) {
                    return desc;
                }
            }
        }
        return null;
    }

    public List<FieldInfo> getFields(String classDesc) {
        for (DexPart part : parts) {
            Integer idx = part.classDefMap.get(classDesc);
            if (idx != null) return part.getFields(idx);
        }
        return new ArrayList<>();
    }

    public List<MethodInfo> getMethods(String classDesc) {
        for (DexPart part : parts) {
            Integer idx = part.classDefMap.get(classDesc);
            if (idx != null) return part.getMethods(idx);
        }
        return new ArrayList<>();
    }

    public String findSingleMethod(String classDesc, Boolean isStatic, String returnDesc, String... paramDescs) {
        String found = null;
        for (MethodInfo m : getMethods(classDesc)) {
            if (m.name.startsWith("<")) continue;
            if (isStatic != null && m.isStatic != isStatic) continue;
            if (returnDesc != null && !returnDesc.equals(m.returnDesc)) continue;
            if (paramDescs != null) {
                if (m.paramDescs.length != paramDescs.length) continue;
                boolean match = true;
                for (int i = 0; i < paramDescs.length; i++) {
                    if (paramDescs[i] != null && !paramDescs[i].equals(m.paramDescs[i])) {
                        match = false;
                        break;
                    }
                }
                if (!match) continue;
            }
            if (found != null && !found.equals(m.name)) return null; // ambiguous
            found = m.name;
        }
        return found;
    }

    public String findMethodByString(String classDesc, String requiredStr, Boolean isStatic, String returnDesc, String... paramDescs) {
        for (MethodInfo m : getMethods(classDesc)) {
            if (m.name.startsWith("<")) continue;
            if (isStatic != null && m.isStatic != isStatic) continue;
            if (returnDesc != null && !returnDesc.equals(m.returnDesc)) continue;
            if (paramDescs != null) {
                if (m.paramDescs.length != paramDescs.length) continue;
                boolean match = true;
                for (int i = 0; i < paramDescs.length; i++) {
                    if (paramDescs[i] != null && !paramDescs[i].equals(m.paramDescs[i])) {
                        match = false;
                        break;
                    }
                }
                if (!match) continue;
            }
            int sIdx = m.dex.findStringIndex(requiredStr);
            if (sIdx >= 0 && m.dex.methodUsesString(m.codeOff, sIdx)) {
                return m.name;
            }
        }
        return null;
    }

    public String findSingleField(String classDesc, Boolean isStatic, String typeDesc) {
        String found = null;
        for (FieldInfo f : getFields(classDesc)) {
            if (isStatic != null && f.isStatic != isStatic) continue;
            if (!typeDesc.equals(f.typeDesc)) continue;
            if (found != null) return null; // ambiguous
            found = f.name;
        }
        return found;
    }

    public interface ClassPredicate {
        boolean test(String desc, List<FieldInfo> fields, List<MethodInfo> methods);
    }

    public String findClassByPredicate(String pkgPrefix, ClassPredicate pred) {
        return findClassByPredicate(pkgPrefix, null, pred);
    }

    public String findClassByPredicate(String pkgPrefix, String superDesc, ClassPredicate pred) {
        for (DexPart part : parts) {
            for (Map.Entry<String, Integer> entry : part.classDefMap.entrySet()) {
                String desc = entry.getKey();
                if (pkgPrefix != null && !desc.startsWith(pkgPrefix)) continue;
                int cidx = entry.getValue();
                if (superDesc != null && !superDesc.equals(part.getSuper(cidx))) continue;
                if (pred.test(desc, part.getFields(cidx), part.getMethods(cidx))) {
                    return desc;
                }
            }
        }
        return null;
    }

    public List<FieldInfo> getWrittenFieldsInMethod(String classDesc, String methodName, String[] paramDescs, String targetClassDesc) {
        List<FieldInfo> out = new ArrayList<>();
        for (MethodInfo m : getMethods(classDesc)) {
            if (!m.name.equals(methodName) || m.codeOff == 0) continue;
            if (paramDescs != null && !java.util.Arrays.equals(m.paramDescs, paramDescs)) continue;
            DexPart part = m.dex;
            int insnsSize = validInsnsSize(part, m.codeOff);
            int insnsOff = m.codeOff + 16;
            int k = 0;
            while (k < insnsSize) {
                int op = part.buf.getShort(insnsOff + k * 2) & 0xFF;
                if ((op >= 0x59 && op <= 0x5f) && k + 1 < insnsSize) {
                    int fIdx = part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
                    if (fIdx < part.fieldSz) {
                        int cIdx = part.buf.getShort(part.fieldOff + fIdx * 8) & 0xFFFF;
                        int tIdx = part.buf.getShort(part.fieldOff + fIdx * 8 + 2) & 0xFFFF;
                        int nIdx = part.buf.getInt(part.fieldOff + fIdx * 8 + 4);
                        String fc = part.getType(cIdx);
                        if (targetClassDesc == null || targetClassDesc.equals(fc)) {
                            out.add(new FieldInfo(false, part.getString(nIdx), part.getType(tIdx), fc));
                        }
                    }
                }
                k += insnWidth(part.buf, insnsOff, k, insnsSize);
            }
            break;
        }
        return out;
    }

    public List<FieldInfo> getWrittenStaticFieldsInMethod(String classDesc, String methodName, String[] paramDescs, String targetClassDesc) {
        List<FieldInfo> out = new ArrayList<>();
        MethodInfo m = findCodeMethod(classDesc, methodName, paramDescs);
        if (m == null) return out;
        DexPart part = m.dex;
        int insnsSize = validInsnsSize(part, m.codeOff);
        int insnsOff = m.codeOff + 16;
        int k = 0;
        while (k < insnsSize) {
            int op = part.buf.getShort(insnsOff + k * 2) & 0xFF;
            if ((op >= 0x67 && op <= 0x6d) && k + 1 < insnsSize) {
                int fIdx = part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
                if (fIdx < part.fieldSz) {
                    int cIdx = part.buf.getShort(part.fieldOff + fIdx * 8) & 0xFFFF;
                    int tIdx = part.buf.getShort(part.fieldOff + fIdx * 8 + 2) & 0xFFFF;
                    int nIdx = part.buf.getInt(part.fieldOff + fIdx * 8 + 4);
                    String fc = part.getType(cIdx);
                    if (targetClassDesc == null || targetClassDesc.equals(fc)) {
                        out.add(new FieldInfo(true, part.getString(nIdx), part.getType(tIdx), fc));
                    }
                }
            }
            k += insnWidth(part.buf, insnsOff, k, insnsSize);
        }
        return out;
    }

    public Map<String, List<FieldInfo>> getWrittenFieldsGroupedByOwner(String classDesc, String methodName, String[] paramDescs) {
        Map<String, List<FieldInfo>> out = new HashMap<>();
        MethodInfo m = findCodeMethod(classDesc, methodName, paramDescs);
        if (m == null) return out;
        DexPart part = m.dex;
        int insnsSize = validInsnsSize(part, m.codeOff);
        int insnsOff = m.codeOff + 16;
        int k = 0;
        while (k < insnsSize) {
            int op = part.buf.getShort(insnsOff + k * 2) & 0xFF;
            if ((op >= 0x59 && op <= 0x5f) && k + 1 < insnsSize) {
                int fIdx = part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
                if (fIdx < part.fieldSz) {
                    int cIdx = part.buf.getShort(part.fieldOff + fIdx * 8) & 0xFFFF;
                    int tIdx = part.buf.getShort(part.fieldOff + fIdx * 8 + 2) & 0xFFFF;
                    int nIdx = part.buf.getInt(part.fieldOff + fIdx * 8 + 4);
                    String fc = part.getType(cIdx);
                    List<FieldInfo> list = out.get(fc);
                    if (list == null) {
                        list = new ArrayList<>();
                        out.put(fc, list);
                    }
                    list.add(new FieldInfo(false, part.getString(nIdx), part.getType(tIdx), fc));
                }
            }
            k += insnWidth(part.buf, insnsOff, k, insnsSize);
        }
        return out;
    }

    public List<FieldInfo> getReadInstanceFieldsInMethod(String classDesc, String methodName, String[] paramDescs, String targetClassDesc) {
        List<FieldInfo> out = new ArrayList<>();
        for (MethodInfo m : getMethods(classDesc)) {
            if (!m.name.equals(methodName) || m.codeOff == 0) continue;
            if (paramDescs != null && !java.util.Arrays.equals(m.paramDescs, paramDescs)) continue;
            DexPart part = m.dex;
            int insnsSize = validInsnsSize(part, m.codeOff);
            int insnsOff = m.codeOff + 16;
            int k = 0;
            while (k < insnsSize) {
                int op = part.buf.getShort(insnsOff + k * 2) & 0xFF;
                if ((op >= 0x52 && op <= 0x58) && k + 1 < insnsSize) {
                    int fIdx = part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
                    if (fIdx < part.fieldSz) {
                        int cIdx = part.buf.getShort(part.fieldOff + fIdx * 8) & 0xFFFF;
                        int tIdx = part.buf.getShort(part.fieldOff + fIdx * 8 + 2) & 0xFFFF;
                        int nIdx = part.buf.getInt(part.fieldOff + fIdx * 8 + 4);
                        String fc = part.getType(cIdx);
                        if (targetClassDesc == null || targetClassDesc.equals(fc)) {
                            out.add(new FieldInfo(false, part.getString(nIdx), part.getType(tIdx), fc));
                        }
                    }
                }
                k += insnWidth(part.buf, insnsOff, k, insnsSize);
            }
            break;
        }
        return out;
    }

    public List<FieldInfo> getReadStaticFieldsInMethod(String classDesc, String methodName, String[] paramDescs, String targetClassDesc) {
        List<FieldInfo> out = new ArrayList<>();
        for (MethodInfo m : getMethods(classDesc)) {
            if (!m.name.equals(methodName) || m.codeOff == 0) continue;
            if (paramDescs != null && !java.util.Arrays.equals(m.paramDescs, paramDescs)) continue;
            DexPart part = m.dex;
            int insnsSize = validInsnsSize(part, m.codeOff);
            int insnsOff = m.codeOff + 16;
            int k = 0;
            while (k < insnsSize) {
                int op = part.buf.getShort(insnsOff + k * 2) & 0xFF;
                if ((op >= 0x60 && op <= 0x66) && k + 1 < insnsSize) {
                    int fIdx = part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
                    if (fIdx < part.fieldSz) {
                        int cIdx = part.buf.getShort(part.fieldOff + fIdx * 8) & 0xFFFF;
                        int tIdx = part.buf.getShort(part.fieldOff + fIdx * 8 + 2) & 0xFFFF;
                        int nIdx = part.buf.getInt(part.fieldOff + fIdx * 8 + 4);
                        String fc = part.getType(cIdx);
                        if (targetClassDesc == null || targetClassDesc.equals(fc)) {
                            out.add(new FieldInfo(true, part.getString(nIdx), part.getType(tIdx), fc));
                        }
                    }
                }
                k += insnWidth(part.buf, insnsOff, k, insnsSize);
            }
            break;
        }
        return out;
    }

    public String getSuperClass(String classDesc) {
        if (classDesc == null) return null;
        for (DexPart part : parts) {
            Integer idx = part.classDefMap.get(classDesc);
            if (idx != null) return part.getSuper(idx);
        }
        return null;
    }

    public boolean isSubclassOf(String classDesc, String targetSuperDesc) {
        if (classDesc == null || targetSuperDesc == null) return false;
        String cur = classDesc;
        for (int hop = 0; hop < 8 && cur != null; hop++) {
            if (targetSuperDesc.equals(cur)) return true;
            cur = getSuperClass(cur);
        }
        return false;
    }

    private MethodInfo findCodeMethod(String classDesc, String methodName, String[] paramDescs) {
        if (classDesc == null || methodName == null) return null;
        for (MethodInfo m : getMethods(classDesc)) {
            if (!m.name.equals(methodName) || m.codeOff == 0) continue;
            if (paramDescs != null && !java.util.Arrays.equals(m.paramDescs, paramDescs)) continue;
            return m;
        }
        return null;
    }

    public List<MethodRef> getCalledMethodsInMethod(String classDesc, String methodName, String[] paramDescs, String targetOwnerDesc) {
        List<MethodRef> out = new ArrayList<>();
        MethodInfo m = findCodeMethod(classDesc, methodName, paramDescs);
        if (m == null) return out;
        DexPart part = m.dex;
        int insnsSize = validInsnsSize(part, m.codeOff);
        int insnsOff = m.codeOff + 16;
        int k = 0;
        while (k < insnsSize) {
            int op = part.buf.getShort(insnsOff + k * 2) & 0xFF;
            if (((op >= 0x6e && op <= 0x72) || (op >= 0x74 && op <= 0x78)) && k + 1 < insnsSize) {
                int mIdx = part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
                if (mIdx < part.methSz) {
                    int cIdx = part.buf.getShort(part.methOff + mIdx * 8) & 0xFFFF;
                    int pIdx = part.buf.getShort(part.methOff + mIdx * 8 + 2) & 0xFFFF;
                    int nIdx = part.buf.getInt(part.methOff + mIdx * 8 + 4);
                    String owner = part.getType(cIdx);
                    if (targetOwnerDesc == null || targetOwnerDesc.equals(owner)) {
                        out.add(new MethodRef(owner, part.getString(nIdx), part.getProtoParams(pIdx), part.getProtoReturn(pIdx)));
                    }
                }
            }
            k += insnWidth(part.buf, insnsOff, k, insnsSize);
        }
        return out;
    }

    public boolean methodHasOpcode(String classDesc, String methodName, String[] paramDescs, int... opcodes) {
        if (opcodes == null || opcodes.length == 0) return false;
        MethodInfo m = findCodeMethod(classDesc, methodName, paramDescs);
        if (m == null) return false;
        DexPart part = m.dex;
        int insnsSize = validInsnsSize(part, m.codeOff);
        int insnsOff = m.codeOff + 16;
        int k = 0;
        while (k < insnsSize) {
            int op = part.buf.getShort(insnsOff + k * 2) & 0xFF;
            for (int target : opcodes) {
                if (op == target) {
                    return true;
                }
            }
            k += insnWidth(part.buf, insnsOff, k, insnsSize);
        }
        return false;
    }

    public String findReadFieldBeforeCall(String classDesc, String methodName, String[] paramDescs,
                                          String fieldTypeDesc, String callOwnerDesc, String callMethodName) {
        MethodInfo m = findCodeMethod(classDesc, methodName, paramDescs);
        if (m == null) return null;
        DexPart part = m.dex;
        int insnsSize = validInsnsSize(part, m.codeOff);
        int insnsOff = m.codeOff + 16;
        String lastField = null;
        int k = 0;
        while (k < insnsSize) {
            int op = part.buf.getShort(insnsOff + k * 2) & 0xFF;
            if ((op >= 0x52 && op <= 0x58) && k + 1 < insnsSize) {
                int fIdx = part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
                if (fIdx < part.fieldSz) {
                    int cIdx = part.buf.getShort(part.fieldOff + fIdx * 8) & 0xFFFF;
                    int tIdx = part.buf.getShort(part.fieldOff + fIdx * 8 + 2) & 0xFFFF;
                    int nIdx = part.buf.getInt(part.fieldOff + fIdx * 8 + 4);
                    if (classDesc.equals(part.getType(cIdx))
                            && (fieldTypeDesc == null || fieldTypeDesc.equals(part.getType(tIdx)))) {
                        lastField = part.getString(nIdx);
                    }
                }
            } else if (((op >= 0x6e && op <= 0x72) || (op >= 0x74 && op <= 0x78)) && k + 1 < insnsSize) {
                int mIdx = part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
                if (mIdx < part.methSz) {
                    int cIdx = part.buf.getShort(part.methOff + mIdx * 8) & 0xFFFF;
                    int nIdx = part.buf.getInt(part.methOff + mIdx * 8 + 4);
                    String owner = part.getType(cIdx);
                    String name = part.getString(nIdx);
                    if ((callOwnerDesc == null || callOwnerDesc.equals(owner))
                            && (callMethodName == null || callMethodName.equals(name))
                            && lastField != null) {
                        return lastField;
                    }
                }
            }
            k += insnWidth(part.buf, insnsOff, k, insnsSize);
        }
        return null;
    }

    public List<String> getReadObjectFieldsAfterConstInt(
            String classDesc, String methodName, String[] paramDescs,
            String ownerDesc, int targetConst, int maxFields) {
        List<String> out = new ArrayList<>();
        if (maxFields <= 0) return out;
        MethodInfo m = findCodeMethod(classDesc, methodName, paramDescs);
        if (m == null) return out;
        DexPart part = m.dex;
        int insnsSize = validInsnsSize(part, m.codeOff);
        int insnsOff = m.codeOff + 16;
        boolean matched = false;
        int k = 0;
        while (k < insnsSize && out.size() < maxFields) {
            int unit = part.buf.getShort(insnsOff + k * 2) & 0xFFFF;
            int op = unit & 0xFF;
            if (!matched) {
                if (matchesConstIntAt(part, insnsOff, k, insnsSize, unit, op, targetConst)) {
                    matched = true;
                }
            } else {
                if (op == 0x0e || op == 0x0f || op == 0x10 || op == 0x11) {
                    break;
                }
                if (op == 0x14 && k + 2 < insnsSize) {
                    int val = part.buf.getInt(insnsOff + (k + 1) * 2);
                    if (isLikelyTlConstructorConst(val)) break;
                } else if (op == 0x54 && k + 1 < insnsSize) { // iget-object
                    int fIdx = part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
                    if (fIdx < part.fieldSz) {
                        int cIdx = part.buf.getShort(part.fieldOff + fIdx * 8) & 0xFFFF;
                        int nIdx = part.buf.getInt(part.fieldOff + fIdx * 8 + 4);
                        if (ownerDesc == null || ownerDesc.equals(part.getType(cIdx))) {
                            String name = part.getString(nIdx);
                            if (name != null) out.add(name);
                        }
                    }
                }
            }
            k += insnWidth(part.buf, insnsOff, k, insnsSize);
        }
        return out;
    }

    public String findReadStaticFieldBeforeString(String classDesc, String methodName, String[] paramDescs,
                                                  String targetOwnerDesc, String fieldTypeDesc, String targetString) {
        MethodInfo m = findCodeMethod(classDesc, methodName, paramDescs);
        if (m == null || targetString == null) return null;
        DexPart part = m.dex;
        int strIdx = part.findStringIndex(targetString);
        if (strIdx < 0) return null;
        int insnsSize = validInsnsSize(part, m.codeOff);
        int insnsOff = m.codeOff + 16;
        String lastField = null;
        int k = 0;
        while (k < insnsSize) {
            int op = part.buf.getShort(insnsOff + k * 2) & 0xFF;
            if ((op >= 0x60 && op <= 0x66) && k + 1 < insnsSize) {
                int fIdx = part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
                if (fIdx < part.fieldSz) {
                    int cIdx = part.buf.getShort(part.fieldOff + fIdx * 8) & 0xFFFF;
                    int tIdx = part.buf.getShort(part.fieldOff + fIdx * 8 + 2) & 0xFFFF;
                    int nIdx = part.buf.getInt(part.fieldOff + fIdx * 8 + 4);
                    if (targetOwnerDesc.equals(part.getType(cIdx))
                            && (fieldTypeDesc == null || fieldTypeDesc.equals(part.getType(tIdx)))) {
                        lastField = part.getString(nIdx);
                    }
                }
            } else if (readConstStringIdx(part, insnsOff, k, insnsSize, op) == strIdx) {
                return lastField;
            }
            k += insnWidth(part.buf, insnsOff, k, insnsSize);
        }
        return null;
    }

    /**
     * Scans a method for the last read int field (or synthetic static int getter) on ownerDesc
     * present in allowedFieldNames immediately preceding a load of targetString.
     */
    public String findReadRowFieldBeforeString(
            String classDesc, String methodName, String[] paramDescs,
            String ownerDesc, Set<String> allowedFieldNames,
            Map<String, String> syntheticGetters, String targetString) {
        MethodInfo m = findCodeMethod(classDesc, methodName, paramDescs);
        if (m == null || ownerDesc == null || allowedFieldNames == null || targetString == null) {
            return null;
        }
        DexPart part = m.dex;
        int strIdx = part.findStringIndex(targetString);
        if (strIdx < 0) return null;
        int insnsSize = validInsnsSize(part, m.codeOff);
        int insnsOff = m.codeOff + 16;
        String lastField = null;
        int k = 0;
        while (k < insnsSize) {
            int op = part.buf.getShort(insnsOff + k * 2) & 0xFF;
            String readField = readRowFieldAt(part, insnsOff, k, insnsSize, op, ownerDesc, allowedFieldNames, syntheticGetters);
            if (readField != null) {
                lastField = readField;
            } else if (readConstStringIdx(part, insnsOff, k, insnsSize, op) == strIdx) {
                return lastField;
            }
            k += insnWidth(part.buf, insnsOff, k, insnsSize);
        }
        return null;
    }

    /**
     * Scans a method for the last read int field (or synthetic static int getter) on ownerDesc
     * present in allowedFieldNames immediately preceding a load of targetInt.
     */
    public String findReadRowFieldBeforeIntConst(
            String classDesc, String methodName, String[] paramDescs,
            String ownerDesc, Set<String> allowedFieldNames,
            Map<String, String> syntheticGetters, int targetInt) {
        MethodInfo m = findCodeMethod(classDesc, methodName, paramDescs);
        if (m == null || ownerDesc == null || allowedFieldNames == null) {
            return null;
        }
        DexPart part = m.dex;
        int insnsSize = validInsnsSize(part, m.codeOff);
        int insnsOff = m.codeOff + 16;
        String lastField = null;
        int k = 0;
        while (k < insnsSize) {
            int unit = part.buf.getShort(insnsOff + k * 2) & 0xFFFF;
            int op = unit & 0xFF;
            String readField = readRowFieldAt(part, insnsOff, k, insnsSize, op, ownerDesc, allowedFieldNames, syntheticGetters);
            if (readField != null) {
                lastField = readField;
            } else if (matchesConstIntAt(part, insnsOff, k, insnsSize, unit, op, targetInt)) {
                return lastField;
            }
            k += insnWidth(part.buf, insnsOff, k, insnsSize);
        }
        return null;
    }

    private static String readRowFieldAt(
            DexPart part, int insnsOff, int k, int insnsSize, int op,
            String ownerDesc, Set<String> allowedFieldNames, Map<String, String> syntheticGetters) {
        if ((op >= 0x52 && op <= 0x58) && k + 1 < insnsSize) {
            int fIdx = part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
            if (fIdx < part.fieldSz) {
                int cIdx = part.buf.getShort(part.fieldOff + fIdx * 8) & 0xFFFF;
                int tIdx = part.buf.getShort(part.fieldOff + fIdx * 8 + 2) & 0xFFFF;
                int nIdx = part.buf.getInt(part.fieldOff + fIdx * 8 + 4);
                if (ownerDesc.equals(part.getType(cIdx)) && "I".equals(part.getType(tIdx))) {
                    String fn = part.getString(nIdx);
                    if (allowedFieldNames.contains(fn)) {
                        return fn;
                    }
                }
            }
        } else if ((op == 0x71 || op == 0x77) && k + 1 < insnsSize
                && syntheticGetters != null && !syntheticGetters.isEmpty()) {
            int mIdx = part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
            if (mIdx < part.methSz) {
                int cIdx = part.buf.getShort(part.methOff + mIdx * 8) & 0xFFFF;
                int pIdx = part.buf.getShort(part.methOff + mIdx * 8 + 2) & 0xFFFF;
                int nIdx = part.buf.getInt(part.methOff + mIdx * 8 + 4);
                if (ownerDesc.equals(part.getType(cIdx))
                        && pIdx < part.protoSz
                        && "I".equals(part.getProtoReturn(pIdx))) {
                    String[] params = part.getProtoParams(pIdx);
                    if (params.length == 1 && ownerDesc.equals(params[0])) {
                        return syntheticGetters.get(part.getString(nIdx));
                    }
                }
            }
        }
        return null;
    }

    private static boolean matchesConstIntAt(
            DexPart part, int insnsOff, int k, int insnsSize, int unit, int op, int target) {
        if (op == 0x12) {
            int val = (unit >> 12) & 0xF;
            if (val >= 8) val -= 16;
            return val == target;
        } else if (op == 0x13 && k + 1 < insnsSize) {
            return part.buf.getShort(insnsOff + (k + 1) * 2) == target;
        } else if (op == 0x14 && k + 2 < insnsSize) {
            return part.buf.getInt(insnsOff + (k + 1) * 2) == target;
        } else if (op == 0x15 && k + 1 < insnsSize) {
            return ((part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF) << 16) == target;
        }
        return false;
    }

    /**
     * Scans a method for the first static field written on targetOwnerDesc (optionally matching
     * fieldTypeDesc) within maxInsns instructions after loading targetString.
     */
    public FieldInfo findStaticFieldWrittenAfterString(
            String classDesc, String methodName, String[] paramDescs,
            String targetString, String targetOwnerDesc, String fieldTypeDesc, int maxInsns) {
        return findFieldWrittenAfterString(
                classDesc, methodName, paramDescs, targetString, targetOwnerDesc, fieldTypeDesc, maxInsns, true);
    }

    /**
     * Scans a method for the first instance field written on targetOwnerDesc (optionally matching
     * fieldTypeDesc) within maxInsns instructions after loading targetString.
     */
    public FieldInfo findInstanceFieldWrittenAfterString(
            String classDesc, String methodName, String[] paramDescs,
            String targetString, String targetOwnerDesc, String fieldTypeDesc, int maxInsns) {
        return findFieldWrittenAfterString(
                classDesc, methodName, paramDescs, targetString, targetOwnerDesc, fieldTypeDesc, maxInsns, false);
    }

    private FieldInfo findFieldWrittenAfterString(
            String classDesc, String methodName, String[] paramDescs,
            String targetString, String targetOwnerDesc, String fieldTypeDesc, int maxInsns, boolean isStatic) {
        MethodInfo m = findCodeMethod(classDesc, methodName, paramDescs);
        if (m == null || targetString == null || maxInsns <= 0) return null;
        DexPart part = m.dex;
        int strIdx = part.findStringIndex(targetString);
        if (strIdx < 0) return null;
        int insnsSize = validInsnsSize(part, m.codeOff);
        int insnsOff = m.codeOff + 16;
        int minOp = isStatic ? 0x67 : 0x59;
        int maxOp = isStatic ? 0x6d : 0x5f;
        int remaining = 0;
        int k = 0;
        while (k < insnsSize) {
            int op = part.buf.getShort(insnsOff + k * 2) & 0xFF;
            int sIdx = readConstStringIdx(part, insnsOff, k, insnsSize, op);
            if (sIdx >= 0) {
                remaining = (sIdx == strIdx) ? maxInsns : 0;
            } else if (remaining > 0) {
                remaining--;
                if ((op >= minOp && op <= maxOp) && k + 1 < insnsSize) {
                    int fIdx = part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
                    if (fIdx < part.fieldSz) {
                        int cIdx = part.buf.getShort(part.fieldOff + fIdx * 8) & 0xFFFF;
                        int tIdx = part.buf.getShort(part.fieldOff + fIdx * 8 + 2) & 0xFFFF;
                        int nIdx = part.buf.getInt(part.fieldOff + fIdx * 8 + 4);
                        String owner = part.getType(cIdx);
                        String type = part.getType(tIdx);
                        if ((targetOwnerDesc == null || targetOwnerDesc.equals(owner))
                                && (fieldTypeDesc == null || fieldTypeDesc.equals(type))) {
                            return new FieldInfo(isStatic, part.getString(nIdx), type, owner);
                        }
                    }
                }
            }
            k += insnWidth(part.buf, insnsOff, k, insnsSize);
        }
        return null;
    }

    private static int validInsnsSize(DexPart part, int codeOff) {
        if (part == null || codeOff <= 0 || codeOff + 16 > part.data.length) return 0;
        int insnsSize = part.buf.getInt(codeOff + 12);
        if (insnsSize <= 0) return 0;
        long endByte = (long) codeOff + 16L + (long) insnsSize * 2L;
        if (endByte > part.data.length) return 0;
        return insnsSize;
    }

    private static int readConstStringIdx(
            DexPart part, int insnsOff, int k, int insnsSize, int op) {
        if ((op == 0x1a || op == 0x1b) && k + 1 < insnsSize) {
            return (op == 0x1a)
                    ? (part.buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF)
                    : (k + 2 < insnsSize ? part.buf.getInt(insnsOff + (k + 1) * 2) : -1);
        }
        return -1;
    }

    private static final int[] OPCODE_WIDTH = new int[]{
            // 0x00..0x0f
            1, 1, 2, 3, 1, 2, 3, 1, 2, 3, 1, 1, 1, 1, 1, 1,
            // 0x10..0x1f
            1, 1, 1, 2, 3, 2, 2, 3, 5, 2, 2, 3, 2, 1, 1, 2,
            // 0x20..0x2f
            2, 1, 2, 2, 3, 3, 3, 1, 1, 2, 3, 3, 3, 2, 2, 2,
            // 0x30..0x3f
            2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1,
            // 0x40..0x4f
            1, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
            // 0x50..0x5f
            2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
            // 0x60..0x6f
            2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 3,
            // 0x70..0x7f
            3, 3, 3, 1, 3, 3, 3, 3, 3, 1, 1, 1, 1, 1, 1, 1,
            // 0x80..0x8f
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            // 0x90..0x9f
            2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
            // 0xa0..0xaf
            2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
            // 0xb0..0xbf
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            // 0xc0..0xcf
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            // 0xd0..0xdf
            2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
            // 0xe0..0xef
            2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            // 0xf0..0xff
            1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 4, 4, 3, 3, 2, 2
    };

    static int insnWidth(ByteBuffer buf, int insnsOff, int k, int insnsSize) {
        int unit = buf.getShort(insnsOff + k * 2) & 0xFFFF;
        if (unit == 0x0100 && k + 1 < insnsSize) {
            int size = buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
            return Math.max(1, 4 + size * 2);
        } else if (unit == 0x0200 && k + 1 < insnsSize) {
            int size = buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFF;
            return Math.max(1, 2 + size * 4);
        } else if (unit == 0x0300 && k + 3 < insnsSize) {
            long elemWidth = buf.getShort(insnsOff + (k + 1) * 2) & 0xFFFFL;
            long size = buf.getInt(insnsOff + (k + 2) * 2) & 0xFFFFFFFFL;
            long units = 4L + (size * elemWidth + 1L) / 2L;
            return (units <= 0 || units > insnsSize - k) ? (insnsSize - k) : (int) units;
        }
        return OPCODE_WIDTH[unit & 0xFF];
    }

    public static String descToJava(String desc) {
        if (desc == null) return null;
        if (desc.startsWith("L") && desc.endsWith(";")) {
            return desc.substring(1, desc.length() - 1).replace('/', '.');
        }
        return desc;
    }

    public static String javaToDesc(String name) {
        if (name == null) return null;
        return "L" + name.replace('.', '/') + ";";
    }

    private static int readUleb128(byte[] data, int[] pos) {
        int result = 0;
        int shift = 0;
        int p = pos[0];
        while (true) {
            int b = data[p++] & 0xFF;
            result |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) break;
            shift += 7;
        }
        pos[0] = p;
        return result;
    }
}
