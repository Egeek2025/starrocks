// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Decoder of the logical MySQL packets that the FE writes for one command (C1 "接结果包"): the packets arrive one by
 * one through {@code MysqlChannel.sendOnePacket}, without the 4-byte header and before the 16 MB split. No FE class is
 * used here, so the decoder is tested offline; the K0 samples (k0-samples/) replace the hand-made packets of the
 * tests once they are captured.
 *
 * <p>Shapes (MySQL client/server protocol, text resultset):
 * <ul>
 *   <li>OK {@code 0x00}: affected rows, last insert id (length-encoded), status, warnings, info;</li>
 *   <li>ERR {@code 0xFF}: error code (2 bytes), {@code #} and SQL state (5 bytes) when present, message;</li>
 *   <li>EOF {@code 0xFE} with a packet shorter than 9 bytes;</li>
 *   <li>resultset: column count (length-encoded), one ColumnDefinition41 per column, EOF (absent when the client
 *   capability CLIENT_DEPRECATE_EOF is set), the rows (one length-encoded string per cell, {@code 0xFB} = NULL),
 *   EOF/OK or ERR.</li>
 * </ul>
 * After the end of a result the decoder expects the next one (a multi-statement sends several).
 */
public final class MysqlPackets {

    /** One column definition as the FE wrote it: the type code, flags and decimals unchanged. */
    public static final class ColumnDef {
        public final String schema;
        public final String table;
        public final String name;
        public final int charset;
        public final long length;
        public final int type;
        public final int flags;
        public final int decimals;

        ColumnDef(String schema, String table, String name, int charset, long length, int type, int flags,
                  int decimals) {
            this.schema = schema;
            this.table = table;
            this.name = name;
            this.charset = charset;
            this.length = length;
            this.type = type;
            this.flags = flags;
            this.decimals = decimals;
        }

        /** NOT_NULL_FLAG of the column definition. */
        public boolean nullable() {
            return (flags & 0x0001) == 0;
        }
    }

    /** How a command ended. */
    public enum EndKind { OK, EOF, ERR }

    /** The end of one result or command. */
    public static final class End {
        public final EndKind kind;
        public final long affectedRows;
        public final int errorCode;
        public final String sqlState;
        public final String message;

        End(EndKind kind, long affectedRows, int errorCode, String sqlState, String message) {
            this.kind = kind;
            this.affectedRows = affectedRows;
            this.errorCode = errorCode;
            this.sqlState = sqlState;
            this.message = message;
        }
    }

    /** Receives what the packets mean, in order. A cell is the raw text bytes, or null for SQL NULL. */
    public interface Listener {
        void onColumns(List<ColumnDef> columns);

        void onRow(List<byte[]> cells);

        void onEnd(End end);
    }

    private enum Expect { FIRST, COLUMN_DEFS, AFTER_COLUMNS, ROWS }

    /** Decodes the packets of one session in order; not thread-safe (one statement at a time). */
    public static final class Decoder {
        private final Listener listener;
        private Expect expect = Expect.FIRST;
        private long columnCount;
        private List<ColumnDef> columns;

        public Decoder(Listener listener) {
            this.listener = listener;
        }

        /** The packet payload, from its position to its limit; the buffer is not modified. */
        public void accept(ByteBuffer packet) {
            Reader r = new Reader(packet.duplicate());
            int first = r.peek();
            switch (expect) {
                case FIRST:
                    if (first == 0x00) {
                        end(ok(r));
                    } else if (first == 0xFF) {
                        end(err(r));
                    } else if (isEof(first, r.remaining())) {
                        end(new End(EndKind.EOF, 0, 0, null, null));
                    } else {
                        columnCount = r.lenencInt();
                        columns = new ArrayList<>();
                        expect = columnCount == 0 ? Expect.FIRST : Expect.COLUMN_DEFS;
                    }
                    break;
                case COLUMN_DEFS:
                    columns.add(columnDef(r));
                    if (columns.size() == columnCount) {
                        listener.onColumns(columns);
                        expect = Expect.AFTER_COLUMNS;
                    }
                    break;
                case AFTER_COLUMNS:
                    expect = Expect.ROWS;
                    if (isEof(first, r.remaining())) {
                        break;          // the EOF after the column definitions
                    }
                    rowOrEnd(r, first);  // CLIENT_DEPRECATE_EOF: the first row (or the end) follows at once
                    break;
                case ROWS:
                default:
                    rowOrEnd(r, first);
                    break;
            }
        }

        private void rowOrEnd(Reader r, int first) {
            if (isEof(first, r.remaining())) {
                end(new End(EndKind.EOF, 0, 0, null, null));
            } else if (first == 0xFF) {
                end(err(r));
            } else {
                List<byte[]> cells = new ArrayList<>((int) columnCount);
                for (long i = 0; i < columnCount; i++) {
                    cells.add(r.peek() == 0xFB ? r.skipNull() : r.lenencBytes());
                }
                listener.onRow(cells);
            }
        }

        private void end(End end) {
            expect = Expect.FIRST;
            columns = null;
            columnCount = 0;
            listener.onEnd(end);
        }
    }

    /** EOF (or the OK that replaces it): 0xFE and shorter than 9 bytes; a row starting with 0xFE is longer. */
    static boolean isEof(int first, int length) {
        return first == 0xFE && length < 9;
    }

    private static End ok(Reader r) {
        r.u8();
        long affected = r.lenencInt();
        return new End(EndKind.OK, affected, 0, null, null);
    }

    private static End err(Reader r) {
        r.u8();
        int code = r.u16();
        String state = null;
        if (r.remaining() > 0 && r.peek() == '#') {
            r.u8();
            state = new String(r.bytes(5), StandardCharsets.US_ASCII);
        }
        return new End(EndKind.ERR, 0, code, state, new String(r.bytes(r.remaining()), StandardCharsets.UTF_8));
    }

    private static ColumnDef columnDef(Reader r) {
        r.lenencBytes();                        // catalog ("def")
        String schema = r.lenencString();
        String table = r.lenencString();
        r.lenencBytes();                        // org_table
        String name = r.lenencString();
        r.lenencBytes();                        // org_name
        r.lenencInt();                          // length of the fixed fields (0x0c)
        int charset = r.u16();
        long length = r.u32();
        int type = r.u8();
        int flags = r.u16();
        int decimals = r.u8();
        return new ColumnDef(schema, table, name, charset, length, type, flags, decimals);
    }

    /** Little-endian reads over a packet. */
    static final class Reader {
        private final ByteBuffer b;

        Reader(ByteBuffer b) {
            this.b = b;
        }

        int remaining() {
            return b.remaining();
        }

        int peek() {
            return b.get(b.position()) & 0xFF;
        }

        int u8() {
            return b.get() & 0xFF;
        }

        int u16() {
            return u8() | (u8() << 8);
        }

        long u24() {
            return u8() | ((long) u8() << 8) | ((long) u8() << 16);
        }

        long u32() {
            return u16() | ((long) u16() << 16);
        }

        long u64() {
            return u32() | (u32() << 32);
        }

        /** Length-encoded integer: < 0xFB itself, 0xFC + 2 bytes, 0xFD + 3 bytes, 0xFE + 8 bytes. */
        long lenencInt() {
            int first = u8();
            if (first < 0xFB) {
                return first;
            }
            switch (first) {
                case 0xFC:
                    return u16();
                case 0xFD:
                    return u24();
                case 0xFE:
                    return u64();
                default:
                    throw new IllegalArgumentException("not a length-encoded integer: 0x" + Integer.toHexString(first));
            }
        }

        byte[] bytes(int n) {
            byte[] out = new byte[n];
            b.get(out);
            return out;
        }

        byte[] lenencBytes() {
            long n = lenencInt();
            if (n > b.remaining()) {
                throw new IllegalArgumentException("length " + n + " beyond the packet (" + b.remaining() + " left)");
            }
            return bytes((int) n);
        }

        String lenencString() {
            return new String(lenencBytes(), StandardCharsets.UTF_8);
        }

        byte[] skipNull() {
            u8();
            return null;
        }
    }

    private MysqlPackets() {
    }
}
