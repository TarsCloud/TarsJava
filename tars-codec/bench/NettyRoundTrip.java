import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.protocol.tars.TarsOutputStream;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import java.util.Arrays;

/** Local regression probe. Compile against the baseline JAR and swap it at runtime. */
public final class NettyRoundTrip {
    private static final int COUNT = 300_000;
    private static volatile long checksum;

    private static void run(ByteBuf buffer) {
        TarsOutputStream out = new TarsOutputStream(buffer);
        long sum = 0;
        for (int i = 0; i < COUNT; i++) {
            buffer.clear();
            out.write(i, 0);
            out.write(12345678901L, 1);
            out.write("hello123世界", 2);
            out.write(3.25, 3);
            TarsInputStream in = TarsInputStream.fromSlice(buffer);
            sum += in.read(0, 0, true) + in.read(0L, 1, true)
                    + in.readString(2, true).length() + (int) in.read(0.0, 3, true);
        }
        checksum = sum;
    }

    private static void measure(ByteBuf buffer) {
        try {
            double[] times = new double[11];
            for (int i = -6; i < times.length; i++) {
                long start = System.nanoTime();
                run(buffer);
                long nanos = System.nanoTime() - start;
                if (checksum != 3703748674050000L) throw new AssertionError(checksum);
                if (i >= 0) times[i] = (double) nanos / COUNT;
            }
            Arrays.sort(times);
            System.out.println("direct=" + buffer.isDirect() + " ns=" + times[times.length / 2]);
        } finally {
            buffer.release();
        }
    }

    public static void main(String[] args) {
        measure(Unpooled.buffer(256));
        measure(Unpooled.directBuffer(256));
    }
}
