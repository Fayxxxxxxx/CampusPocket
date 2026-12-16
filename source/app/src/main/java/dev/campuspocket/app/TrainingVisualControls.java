package dev.campuspocket.app;

final class TrainingVisualControls {
    static PageModel.Bounds taskCardNext(TrainingMarkers.Pixels pixels, int width, int height) {
        int start = -1;
        int step = Math.max(1, width / 450);
        for (int y = scaled(height, .65); y < scaled(height, .91); y += step) {
            // An accessibility floating bubble can cover the right dark margin
            // without covering the card's blue Next button (actual screenshot).
            // Require the left dark backdrop and both white inner margins instead.
            boolean button = dark(sample(pixels, width, .028, y))
                    && paper(sample(pixels, width, .21, y)) && paper(sample(pixels, width, .79, y))
                    && blue(sample(pixels, width, .335, y)) && blue(sample(pixels, width, .385, y))
                    && blue(sample(pixels, width, .615, y)) && blue(sample(pixels, width, .665, y));
            if (button) {
                if (start < 0) start = y;
            } else if (start >= 0) {
                if (y - start >= width * .045 && y - start <= width * .16) {
                    return new PageModel.Bounds(scaled(width, .33), start, scaled(width, .67), y);
                }
                start = -1;
            }
        }
        return null;
    }

    /** Tutorial overlay from the supplied Step 1 screenshot: small cyan-rimmed
     * blue OK button over a dimmed page, to the left below the large green tip. */
    static PageModel.Bounds tutorialOkay(TrainingMarkers.Pixels pixels, int width, int height) {
        int left = scaled(width, .15), right = scaled(width, .42);
        int top = scaled(height, .739), bottom = scaled(height, .794);
        if (top < 0 || bottom >= height || !dark(sample(pixels, width, .03, scaled(height, .76)))
                || !dark(sample(pixels, width, .90, scaled(height, .76)))) return null;
        int blueCount = 0, rimCount = 0;
        int step = Math.max(2, width / 190);
        for (int y = top; y < bottom; y += step) {
            for (int x = left; x < right; x += step) {
                int rgb = pixels.rgb(x, y);
                int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
                if (b > 200 && b - r > 60 && b - g > 20 && g > 80) blueCount++;
                if (g > 165 && b > 130 && g - r > 40 && b - r > 30) rimCount++;
            }
        }
        if (blueCount < 40 || rimCount < 20) return null;
        return new PageModel.Bounds(scaled(width, .18), scaled(height, .744),
                scaled(width, .38), scaled(height, .785));
    }

    static PageModel.Bounds pressToTalk(TrainingMarkers.Pixels pixels, int width, int height) {
        int start = -1, longestStart = 0, longestEnd = 0;
        int step = Math.max(1, width / 500);
        for (int y = scaled(height, .75); y < scaled(height, .985); y += step) {
            boolean rim = side(pixels, width, y, .029, .083) && side(pixels, width, y, .917, .971)
                    && paper(sample(pixels, width, .29, y)) && paper(sample(pixels, width, .71, y));
            if (rim) {
                if (start < 0) start = y;
            } else if (start >= 0) {
                if (y - start > longestEnd - longestStart) {
                    longestStart = start;
                    longestEnd = y;
                }
                start = -1;
            }
        }
        if (longestEnd - longestStart < width * .052 || longestEnd - longestStart > width * .20) return null;
        int center = (longestEnd + longestStart) / 2;
        int reach = scaled(width, .099);
        return new PageModel.Bounds(scaled(width, .13), Math.max(0, center - reach),
                scaled(width, .87), Math.min(height, center + reach));
    }

    /** 屏幕底部的蓝色圆形"点击录音"按钮（视觉定位，避免 WebView 坐标错位）。 */
    static PageModel.Bounds recordButton(TrainingMarkers.Pixels pixels, int width, int height) {
        return blueBlob(pixels, width, height, .28, .72, .62, .97);
    }

    private static boolean side(TrainingMarkers.Pixels pixels, int width, int y, double start, double finish) {
        for (int x = scaled(width, start); x <= scaled(width, finish); x++) {
            int rgb = pixels.rgb(x, y);
            int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
            if (b > 200 && b - r > 35 && b - g > 26) return true;
        }
        return false;
    }

    private static int sample(TrainingMarkers.Pixels pixels, int width, double x, int y) {
        return pixels.rgb(scaled(width, x), y);
    }

    /**
     * Step 3 题干上方的蓝色圆形"听示范"按钮。
     * WebView 上报的按钮坐标经常错位，所以用截图里的蓝色圆定位真实位置。
     */
    static PageModel.Bounds speechDemo(TrainingMarkers.Pixels pixels, int width, int height) {
        return blueBlob(pixels, width, height, .15, .85, .13, .40);
    }

    /**
     * 在指定区域内找"最密集的蓝色色块"并返回其中心。
     * 比全区域质心可靠：页面上有多个蓝色元素时不会被拉到中间空白处。
     */
    static PageModel.Bounds blueBlob(TrainingMarkers.Pixels pixels, int width, int height,
                                     double leftRatio, double rightRatio,
                                     double topRatio, double bottomRatio) {
        int left = scaled(width, leftRatio), right = scaled(width, rightRatio);
        int top = scaled(height, topRatio), bottom = scaled(height, bottomRatio);
        int step = Math.max(2, width / 160);
        int cell = Math.max(8, width / 10);
        java.util.HashMap<Integer, Integer> grid = new java.util.HashMap<>();
        for (int y = top; y < bottom; y += step) {
            for (int x = left; x < right; x += step) {
                int rgb = pixels.rgb(x, y);
                int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
                // U校园 的麦克风/喇叭是蓝紫色渐变：b 高、明显大于 g，r 可能较高（紫）。
                if (b > 150 && b - g > 40 && b - r > -30) {
                    int key = (x / cell) * 1000 + (y / cell);
                    Integer old = grid.get(key);
                    grid.put(key, old == null ? 1 : old + 1);
                }
            }
        }
        int bestKey = -1, bestCount = 0;
        for (java.util.Map.Entry<Integer, Integer> e : grid.entrySet()) {
            if (e.getValue() > bestCount) {
                bestCount = e.getValue();
                bestKey = e.getKey();
            }
        }
        if (bestCount < 8 || bestKey < 0) return null;
        int cx = (bestKey / 1000) * cell + cell / 2;
        int cy = (bestKey % 1000) * cell + cell / 2;
        int radius = Math.max(10, scaled(width, .05));
        return new PageModel.Bounds(cx - radius, cy - radius, cx + radius, cy + radius);
    }

    /**
     * U校园「对话设置」里的「文本显示」开关：轨道蓝色=开，灰色=关。
     * yCenter 是「开启后，AI对话内容将显示文本」说明行的中心；开关本身不在无障碍树里。
     */
    static Boolean dialogueTextSwitchOn(TrainingMarkers.Pixels pixels, int width, int height, int yCenter) {
        if (width < 250 || height <= 0 || yCenter < 0 || yCenter >= height) return null;
        int left = scaled(width, .60), right = scaled(width, .90);
        int half = Math.max(4, scaled(width, .016));
        int top = Math.max(0, yCenter - half), bottom = Math.min(height - 1, yCenter + half);
        int step = Math.max(2, width / 160);
        int blue = 0, gray = 0;
        for (int y = top; y <= bottom; y += step) {
            for (int x = left; x <= right; x += step) {
                int rgb = pixels.rgb(x, y);
                if (blue(rgb)) blue++;
                else if (switchGray(rgb)) gray++;
            }
        }
        if (blue >= 20) return Boolean.TRUE;
        if (gray >= 20) return Boolean.FALSE;
        return null;
    }

    private static boolean switchGray(int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        return r >= 190 && r <= 235 && Math.abs(r - g) <= 8 && Math.abs(g - b) <= 8;
    }

    private static int scaled(int size, double ratio) { return (int) Math.round(size * ratio); }

    private static boolean dark(int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        return r >= 35 && r <= 125 && g <= 135 && b <= 150 && Math.abs(b - r) <= 44;
    }

    private static boolean paper(int rgb) {
        return (rgb >> 16 & 255) > 222 && (rgb >> 8 & 255) > 222 && (rgb & 255) > 222;
    }

    private static boolean blue(int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        return b > 205 && b - r > 75 && b - g > 48 && g > 66;
    }
}
