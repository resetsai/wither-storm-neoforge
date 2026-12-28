import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/** Original 16-pixel tiles. Run with JDK 21 from the project root. No input images. */
public final class ShellTextures {
    private static final int SIZE = 16;
    private static final int[] STONE = {
            0x0C0916, 0x151122, 0x1B172B, 0x241F37, 0x2F2945, 0x3F3857, 0x544B70, 0x75688F
    };
    // Scalloped lips of two overlapping plates. Outer texels match around every variant.
    private static final int[][] HIGH = {
            {1,1,1,2,2,3,3,4,4,3,3,2,2,2,1},
            {1,1,1,1,2,2,3,3,3,4,4,4,3,2,1},
            {1,1,2,3,3,4,4,4,3,3,2,2,1,1,1}
    };
    private static final int[][] LOW = {
            {10,10,9,9,9,8,8,8,9,9,10,10,11,11,10},
            {10,10,10,11,11,10,10,9,9,9,8,8,8,9,10},
            {10,10,9,8,8,8,9,10,10,11,11,11,10,10,10}
    };
    // Each line is a hand-set polyline of pixel centres.
    private static final int[][][] VEINS = {
            {
                {0,10, 2,10, 5,7, 8,7, 9,6, 11,6, 14,10, 15,10},
                {6,0, 6,2, 8,4, 8,7}, {4,8, 4,11, 6,13, 6,15},
                {2,10, 1,12}, {9,6, 11,3, 12,3}, {11,6, 11,10, 13,12}
            }, {
                {0,10, 1,10, 4,7, 5,7, 7,5, 10,5, 11,6, 11,8, 13,10, 15,10},
                {6,0, 6,1, 4,3, 4,7}, {10,5, 8,8, 8,11, 6,13, 6,15},
                {8,10, 5,10, 4,12}, {11,7, 13,5}, {4,3, 2,3}
            }
    };
    private static final int[] PULSE = {0, 78, 224, 255, 158, 95, 49, 18};
    private static final String[] GEODE = {
            "................",
            ".........a......",
            ".........aa.....",
            ".......abbba....",
            ".....abbcdbba...",
            "....abccdeba....",
            "...abdcdeecba...",
            "....acdeeecba...",
            "....abdeedca....",
            "...abcddcbba....",
            "...abcccba......",
            "....abbba.......",
            "....aba.........",
            "....aa..........",
            "................",
            "................"
    };
    private static final int[] QUIET = {0x351568, 0x5D209D, 0x8B3FCC, 0xBC77EC, 0xE2B1FF};
    private static final int[] FLARE = {0x542393, 0xA348E7, 0xDA91FF, 0xEECFFF, 0xFFFAEA};

    private static int mix(int a, int b, int weight) {
        int color = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            int x = a >> shift & 255, y = b >> shift & 255;
            color |= (x * (255 - weight) + y * weight + 127) / 255 << shift;
        }
        return color;
    }

    private static int plate(int x, int y, int variant) {
        if (x == 0 || y == 0) variant = 0;
        int upper = HIGH[variant][x], lower = LOW[variant][x];
        boolean front = y >= upper && y < lower;
        int offset = Math.floorMod(y - (front ? upper : lower), 15);
        int thickness = front ? lower - upper : upper + 15 - lower;
        int facet = Math.floorMod(x + (front ? 0 : 7) + offset / 2 + variant * 3, 15);
        int fleck = (x * 53 + y * 31 + x * y * 7 + variant * 5) % 17;
        int tone = offset == 0 ? 0 : offset == 1 ? 5 : offset == 2 ? 4 : offset >= thickness - 2 ? 2 : 3;
        if (offset > 0) {
            if (facet == 0 || facet == 1 && offset > 2) tone -= 2;
            if (facet >= 2 && facet <= 5) tone++;
            if (fleck < 3) tone--;
            if (fleck == 9) tone++;
        }
        return STONE[Math.clamp(tone, 0, STONE.length - 1)];
    }

    private static double distanceSquared(int x, int y, int[] line) {
        double best = Double.MAX_VALUE;
        for (int i = 2; i < line.length; i += 2) {
            int ax = line[i - 2], ay = line[i - 1], dx = line[i] - ax, dy = line[i + 1] - ay;
            double t = Math.clamp(((x - ax) * dx + (y - ay) * dy) / (double) (dx * dx + dy * dy), 0, 1);
            double u = x - ax - t * dx, v = y - ay - t * dy;
            best = Math.min(best, u * u + v * v);
        }
        return best;
    }

    private static int vein(int x, int y, int variant) {
        if (x == 0 || y == 0) variant = 0;
        int color = plate(x, y, variant);
        int[][] paths = VEINS[variant];
        double distance = 100;
        for (int i = 0; i < paths.length; i++) {
            double d = distanceSquared(x, y, paths[i]);
            distance = Math.min(distance, i < 3 ? d : d * 1.8 + .26);
        }
        int chip = (x * 47 + y * 23 + x * y * 11) % 13;
        if (distance < .26) return chip < 2 ? 0xE1AAFF : chip < 7 ? 0xA457FB : 0x7735D5;
        if (distance < .6) return chip < 8 ? 0x6723B2 : 0x9543E4;
        if (distance < 1.4) return mix(color, chip < 6 ? 0x35105F : 0x511589, 200);
        if (distance < 3.5) return mix(color, 0x481771, 94);
        return color;
    }

    private static int texel(int x, int y, int variant, boolean crystal, int frame) {
        int u = x % 15, v = y % 15;
        if (!crystal) return plate(u, v, variant);
        int color = vein(u, v, variant);
        if (frame < 0) return color;
        int band = GEODE[y].charAt(x) - 'a';
        if (band >= 0) return mix(QUIET[band], FLARE[band], PULSE[frame]);
        int r2 = (u - 7) * (u - 7) + (v - 7) * (v - 7);
        return mix(color, 0x831FCF, Math.max(0, 45 - r2) * PULSE[frame] / 120);
    }

    private static void write(Path dir, String name, int variant, boolean crystal, boolean animated) throws IOException {
        int frames = animated ? PULSE.length : 1;
        var image = new BufferedImage(SIZE, SIZE * frames, BufferedImage.TYPE_INT_ARGB);
        for (int frame = 0; frame < frames; frame++) {
            for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
                int rgb = texel(x, y, variant, crystal, animated ? frame : -1);
                // Every alternate model and animation phase must meet the same edge samples.
                if ((x == 0 || y == 0 || x == SIZE - 1 || y == SIZE - 1)
                        && rgb != texel(x % 15, y % 15, 0, crystal, -1)) {
                    throw new IllegalStateException("Discontinuous edge on " + name + " frame " + frame);
                }
                image.setRGB(x, frame * SIZE + y, 0xFF000000 | rgb);
            }
        }
        ImageIO.write(image, "PNG", dir.resolve(name + ".png").toFile());
    }

    // Broken concentric ridges, occasional violet mineral inclusions. These
    // stay subdued when the same block covers a large area.
    private static void storm(Path dir,int variant,String suffix) throws IOException {
        int[] basalt = {0x0B0B12,0x101018,0x15151E,0x1B1A25,0x22212F,0x2A2938,0x383549,0x49435D};
        int[][] ridges = {
                {1,1,1,2,2,3,3,3,4,4,4,3,3,2,1},
                {1,1,2,2,2,2,1,1,0,0,0,0,1,1,1},
                {1,1,1,1,0,0,0,0,1,1,2,2,2,1,1}
        };
        var image = new BufferedImage(SIZE,SIZE,BufferedImage.TYPE_INT_ARGB);
        for (int row=0; row<SIZE; row++) for (int col=0; col<SIZE; col++) {
            int x=col%15, y=row%15;
            int k=x==0 || y==0 ? 0 : variant;
            int scatter = (x*23 + y*47 + x*y*17 + k*7)%29;
            int seam = Math.floorMod(y-ridges[k][x]-(y>=7 ? 8-x/6 : 0),15);
            int tone = switch (seam) {
                case 0 -> 0;
                case 1 -> 5;
                case 2,3 -> 4;
                case 4,5 -> 3;
                default -> 2;
            };
            if (scatter<4) tone++;
            if (scatter>22 || (x+y/3+k)%7==0) tone--;
            int color=basalt[Math.clamp(tone,0,7)];
            if (seam==0 && (x+5*k)%15<4 && x!=0) color=mix(color,0x723AAF,scatter<6?204:100);
            if (seam==1 && x==5+2*k) color=0x59446E;
            image.setRGB(col,row,0xff000000|color);
        }
        ImageIO.write(image,"PNG",dir.resolve("storm_block"+suffix+".png").toFile());
    }

    public static void main(String[] args) throws IOException {
        var dir = Path.of(args.length == 0 ? "src/flex/resources/assets/witherstorm/textures/block" : args[0]);
        Files.createDirectories(dir);
        for (int i = 0; i < 3; i++) {
            String suffix = i == 0 ? "" : "_" + (i + 1);
            write(dir, "night_plate" + suffix, i, false, false);
            storm(dir,i,suffix);
            if (i < 2) write(dir, "crystal_vein" + suffix, i, true, false);
        }
        write(dir, "pulse_node", 0, true, true);
    }
}
