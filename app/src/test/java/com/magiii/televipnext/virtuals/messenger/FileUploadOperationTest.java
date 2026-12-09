package com.magiii.televipnext.virtuals.messenger;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class FileUploadOperationTest {

    static class IntConnOp {
        int uploadConnectionsCount = 4;
    }

    static class ByteConnOp {
        byte f = 4;
    }

    static class ShortConnOp {
        short conn = 4;
    }

    @Test
    public void readsAndWritesIntByteAndShortFields() {
        IntConnOp intOp = new IntConnOp();
        assertEquals(4, FileUploadOperation.readSmallIntField(intOp, "uploadConnectionsCount"));
        FileUploadOperation.writeSmallIntField(intOp, "uploadConnectionsCount", 8);
        assertEquals(8, intOp.uploadConnectionsCount);

        ByteConnOp byteOp = new ByteConnOp();
        assertEquals(4, FileUploadOperation.readSmallIntField(byteOp, "f"));
        FileUploadOperation.writeSmallIntField(byteOp, "f", 8);
        assertEquals((byte) 8, byteOp.f);

        // Byte writes clamp rather than overflowing signed byte range
        FileUploadOperation.writeSmallIntField(byteOp, "f", 300);
        assertEquals(Byte.MAX_VALUE, byteOp.f);

        ShortConnOp shortOp = new ShortConnOp();
        assertEquals(4, FileUploadOperation.readSmallIntField(shortOp, "conn"));
        FileUploadOperation.writeSmallIntField(shortOp, "conn", 8);
        assertEquals((short) 8, shortOp.conn);

        // Missing or null targets no-op safely
        assertEquals(0, FileUploadOperation.readSmallIntField(null, "f"));
        assertEquals(0, FileUploadOperation.readSmallIntField(byteOp, "missing"));
        FileUploadOperation.writeSmallIntField(byteOp, "missing", 8);
    }
}
