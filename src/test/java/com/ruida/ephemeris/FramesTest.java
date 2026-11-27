package com.ruida.ephemeris;

import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.zip.DataFormatException;
import static org.junit.jupiter.api.Assertions.*;

class FramesTest {
    private static final byte[] GOLDEN = HexFormat.of().parseHex(
            "455448450011aa01484a010a0001000300030000f1d9aa8645161616161616161616161616a74d");
    private static final byte[] BYTES = HexFormat.of().parseHex("f1d9aa");

    @Test void wireLayoutMatchesReferenceAndSupportsBackToBackFrames() throws Exception {
        byte[] frame = Frames.star(BYTES, 0, 3, 1);
        assertArrayEquals(GOLDEN, frame);
        var in = new DataInputStream(new ByteArrayInputStream(ByteBuffer.allocate(frame.length * 2).put(frame).put(frame).array()));
        for (int i = 0; i < 2; i++) {
            var chunks = Frames.chunks(Frames.read(in));
            assertEquals(1, chunks.size());
            assertArrayEquals(BYTES, chunks.get(0).data());
        }
        assertNull(Frames.read(in));
    }

    @Test void corruptOrTruncatedFramesFailBeforePublishing() throws Exception {
        byte[] broken = GOLDEN.clone();
        broken[16] ^= 1;
        assertThrows(IOException.class, () -> Frames.read(new DataInputStream(new ByteArrayInputStream(broken))));
        var original = Frames.read(new DataInputStream(new ByteArrayInputStream(GOLDEN)));
        original.payload()[original.payload().length - 2] ^= 1;
        assertThrows(DataFormatException.class, () -> Frames.chunks(original));
        assertThrows(IOException.class, () -> Frames.read(new DataInputStream(new ByteArrayInputStream(GOLDEN, 0, 12))));
    }

    @Test void multipleGroupsAndLargeUnsignedOffsetsAreSupported() throws Exception {
        var bytes = ByteBuffer.allocate(22);
        bytes.put((byte)'H').put((byte)'J').put((byte)255).put((byte)10).putShort((short)2);
        for (int offset : new int[]{40000,40001}) {
            bytes.putShort((short)1).putShort((short)65535).putShort((short)offset).put((byte)73);
        }
        bytes.put(Frames.checksum(bytes.array(),2,bytes.position())).put((byte)'E');
        var groups = Frames.chunks(new Frames.Frame(0xaa,1,bytes.array(),new byte[12]));
        assertEquals(40000,groups.get(0).offset());
        assertEquals(65535,groups.get(1).total());
    }

    @Test void missingChunkCannotReplaceTheLastGoodSnapshot() {
        var assembly = new Frames.Assembly();
        assertNull(assembly.accept(new Frames.Chunk(3,0,new byte[]{1})));
        assertNull(assembly.accept(new Frames.Chunk(3,2,new byte[]{3})));
        assertNull(assembly.accept(new Frames.Chunk(3,1,new byte[]{2,3})));
        assertNull(assembly.accept(new Frames.Chunk(3,0,new byte[]{4,5})));
        assertArrayEquals(new byte[]{4,5,6},assembly.accept(new Frames.Chunk(3,2,new byte[]{6})));
    }
}
