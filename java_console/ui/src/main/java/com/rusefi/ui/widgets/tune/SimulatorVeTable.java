package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.ini.reader.IniFileReaderUtil;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * [tag:ve_autotune_page] The simulator demo's VE table as a one-table INI and image in memory, so the demo
 * shows in Tuning's own table editor like the ECU's VE table: same colours, selection and tools. Nothing here
 * reaches the ECU. Values are F32, so the learner's values round-trip exactly.
 */
final class SimulatorVeTable {
    static final String TABLE = "simulatorVeTbl";

    final IniFileModel ini;
    final ConfigurationImage image;
    private final int rows;
    private final int cols;
    private final int veOffset;

    SimulatorVeTable(double[] rpmAxis, double[] loadAxis, double[][] ve) {
        cols = rpmAxis.length;
        rows = loadAxis.length;
        int loadOffset = cols * 4;
        veOffset = loadOffset + rows * 4;
        int size = veOffset + rows * cols * 4;
        String text = "signature = \"autotune simulator\"\n"
            + "[Constants]\npage = 1\n"
            + "simRpmBins = array, F32, 0, [" + cols + "], \"RPM\", 1, 0, 0, 30000, 0\n"
            + "simLoadBins = array, F32, " + loadOffset + ", [" + rows + "], \"load\", 1, 0, 0, 1000, 0\n"
            + String.format(Locale.ROOT, "simVeTable = array, F32, %d, [%dx%d], \"%%\", 1, 0, 0, 999, 1\n", veOffset, cols, rows)
            + "[TableEditor]\n"
            + "table = " + TABLE + ", simulatorVeMap, \"Simulator VE\", 1\n"
            + "xBins = simRpmBins, RPM\nyBins = simLoadBins, MAP\nzBins = simVeTable\n";
        try {
            RawIniFile raw = IniFileReaderUtil.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), "simulator");
            ini = IniFileReaderUtil.readIniFile(raw, "", meta(size));
        } catch (RuntimeException | com.rusefi.ini.reader.IniParsingException e) {
            throw new IllegalStateException("simulator table: " + e.getMessage(), e);
        }
        image = new ConfigurationImage(new byte[size], ByteOrder.LITTLE_ENDIAN);
        ByteBuffer b = buffer();
        for (int c = 0; c < cols; c++) {
            b.putFloat(c * 4, (float) rpmAxis[c]);
        }
        for (int r = 0; r < rows; r++) {
            b.putFloat(loadOffset + r * 4, (float) loadAxis[r]);
        }
        write(ve);
    }

    /** One page of {@code size} bytes; the protocol commands are never used, nothing talks to an ECU. */
    private static IniFileMetaInfo meta(int size) {
        return new IniFileMetaInfo() {
            @Override
            public int getnPages() {
                return 1;
            }

            @Override
            public int getOchBlockSize() {
                return 0;
            }

            @Override
            public String getSignature() {
                return "autotune simulator";
            }

            @Override
            public String getPageReadCommand(int pageIndex) {
                return "";
            }

            @Override
            public int getPageSize(int pageIndex) {
                return size;
            }
        };
    }

    private ByteBuffer buffer() {
        return ByteBuffer.wrap(image.getContent()).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** @return whether any cell changed */
    boolean write(double[][] ve) {
        ByteBuffer b = buffer();
        boolean changed = false;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int at = veOffset + (r * cols + c) * 4;
                float v = (float) ve[r][c];
                if (b.getFloat(at) != v) {
                    b.putFloat(at, v);
                    changed = true;
                }
            }
        }
        return changed;
    }

    double[][] read() {
        ByteBuffer b = buffer();
        double[][] ve = new double[rows][cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                ve[r][c] = b.getFloat(veOffset + (r * cols + c) * 4);
            }
        }
        return ve;
    }
}
