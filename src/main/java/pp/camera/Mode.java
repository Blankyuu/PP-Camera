package pp.camera;

import java.text.Normalizer;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import com.google.gson.JsonParser;

enum Mode {
    SINGLE("single", 1, 1, "原生单拍 人像 景深 光圈 测距 对焦 间隔 序列 建筑复拍 时间慢门 portrait focus interval series architecture shutter aperture 定格 抓拍 齿轮清晰 凝固运动 多人照 多人合影 团体照 定时 定时拍摄 倒计时 timer selftimer T117 玩家人像 列车摄影 战斗 机械工厂 native snapshot freeze ysdp T047"),
    HIGH("high", 1, 2, "高清单拍 高清放大 双倍 2倍 2x 2× 建筑摄影 静物 细节 壁纸 抗锯齿 原尺寸抗锯齿 抗锯齿单拍 抗锯齿单拍实验 nativeaa antialiasing ssaa high resolution supersampling gqdp"),
    STACK4("stack4", 4, 1, "长曝光4帧 轻拖影 轻柔 短拖影 4帧平均 机械 列车 long exposure 4 frames"),
    STACK16("stack16", 16, 1, "长曝光16帧 瀑布流水 丝绸流水 水变柔 水丝 柔水 列车拉丝 人流 16帧平均 silky water long exposure 16 frames T050 T121"),
    DOUBLE("double", 2, 1, "双重曝光 双曝 重曝 两张融合 叠图 两次快门 轮廓 梦幻 50% double exposure blend scbg szbg T065");

    final String id;
    final int frames, scale;
    private final Set<String> keywords = new HashSet<>();
    private final Set<String> codes = new HashSet<>();
    private static final Pattern NUMBER = Pattern.compile("\\d+");

    static {
        for (String lang : List.of("zh_cn", "en_us")) {
            String resource = "/assets/pp_camera/lang/" + lang + ".json";
            try (var stream = Mode.class.getResourceAsStream(resource)) {
                if (stream == null) continue;
                var json = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
                for (Mode mode : values()) mode.addTitles(mode.keywords, key ->
                        json.has(key) ? json.get(key).getAsString() : "");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    Mode(String id, int frames, int scale, String aliases) {
        this.id = id;
        this.frames = frames;
        this.scale = scale;
        if (frames == 4 || frames == 16)
            aliases += " 固定机位慢门 长曝 拉丝 拖影 水流 线性平均 堆栈 motion blur motionblur slow shutter slowshutter longexposure stacking average mm cbg T049";
        keywords.add(id);
        for (String alias : aliases.split(" ")) {
            (alias.matches("T\\d+") ? codes : keywords).add(normalize(alias));
        }
    }

    private void addTitles(Set<String> words, Function<String,String> translate) {
        for (String tab : List.of("auto", "creative", "pro")) {
            String key = "pp_camera." + tab + "." + id;
            String title = translate.apply(key);
            if (!title.isBlank() && !title.equals(key)) words.add(normalize(title));
        }
    }

    static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}×]+", "");
    }

    // Lower ranks win. Never match pieces of technique IDs or digits inside larger numbers.
    int rank(String term, List<String> tokens, Function<String,String> translate) {
        Set<String> words = keywords;
        if (translate != null) {
            words = new HashSet<>(keywords);
            addTitles(words, translate);
        }
        if (codes.contains(term) || words.contains(term)) return 0;
        if (term.matches("t\\d+")) return 3;
        if (matches(words, term)) return 1;
        for (String token : tokens) if (!matches(words, token)) return 3;
        return 2;
    }

    private boolean matches(Set<String> words, String token) {
        if (token.matches("t\\d+")) return codes.contains(token);
        for (String word : words) {
            if (!word.contains(token)) continue;
            var numbers = NUMBER.matcher(token);
            boolean match = true;
            while (numbers.find()) {
                String number = numbers.group();
                if (NUMBER.matcher(word).results().noneMatch(n -> n.group().equals(number))) {
                    match = false;
                    break;
                }
            }
            if (match) return true;
        }
        return false;
    }

    static Mode parse(String id) {
        for (Mode mode : values()) if (mode.id.equals(id)) return mode;
        throw new IllegalArgumentException("Unknown capture mode");
    }
}
