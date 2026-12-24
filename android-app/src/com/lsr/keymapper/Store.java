package com.lsr.keymapper;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/** 所有游戏的键位，存在 SharedPreferences。 */
final class Store {
    private static Store instance;
    private final SharedPreferences prefs;
    static final int MAX_GAMES = 60;                            // 防止存档无限膨胀
    final List<Profile> profiles = new ArrayList<>();
    int selected;
    // 悬浮球与游标：所有游戏共用，只存在手机
    int bubbleSize, cursorSize;                          // dp
    int cursorFps;                                       // 游戏游标的画面更新率：60 / 90 / 120
    boolean opaque;                                      // 降低透明度：玻璃改成不透明
    /** 手机本身的触控方向修正（转几个 90°）：-1 = 自动，用开悬浮球时量到的 measuredTurn。
     *  有些平板的屏幕是直著装、再由系统转成横屏，USB 触控跟著面板走，和 APP 读到的方向差 90°。 */
    int touchTurn, measuredTurn;
    float bubbleAlpha, bubbleX, bubbleY;                 // 位置是可用范围的比例，转屏后仍在画面内
    int toggleCode;                                      // 显示／隐藏游戏游标的按键，所有游戏共用（有些键盘没有 `）
    boolean cursorHold;                                  // 呼出游标的方式：false = 按一下切换，true = 按住显示，所有游戏共用

    static synchronized Store get(Context c) {
        if (instance == null) instance = new Store(c.getApplicationContext());
        return instance;
    }

    private Store(Context c) {
        prefs = c.getSharedPreferences("profiles", Context.MODE_PRIVATE);
        try {
            JSONArray a = new JSONArray(prefs.getString("list", "[]"));
            for (int i = 0; i < a.length(); i++) profiles.add(fromJson(a.getJSONObject(i)));
        } catch (JSONException e) {
            android.util.Log.e("keymapper", "键位存档损坏", e);
            // 保留原始内容，避免下次保存时覆盖掉
            prefs.edit().putString("list_broken", prefs.getString("list", "")).apply();
        }
        if (profiles.isEmpty()) profiles.add(Profile.defaults("我的游戏"));
        GlassView.opaque = opaque = prefs.getBoolean("opaque", false);
        bubbleSize = prefs.getInt("bubbleSize", 36);
        cursorSize = Math.max(16, Math.min(80, prefs.getInt("cursorSize", 28)));   // 2.1 以前只有 22/28/38 三档
        cursorFps = prefs.getInt("cursorFps", 120);
        bubbleAlpha = prefs.getFloat("bubbleAlpha", .5f);
        touchTurn = prefs.getInt("touchTurn", -1);
        measuredTurn = prefs.getInt("measuredTurn", 0) & 3;
        bubbleX = prefs.getFloat("bubbleX", 0);
        bubbleY = prefs.getFloat("bubbleY", .15f);
        selected = Math.max(0, Math.min(prefs.getInt("selected", 0), profiles.size() - 1));
        toggleCode = prefs.getInt("toggle", current().toggleCode);   // 2.1 以前每个游戏各存一个，沿用目前游戏的
        cursorHold = prefs.getBoolean("cursorHold", false);
        for (Profile p : profiles) { p.toggleCode = toggleCode; p.cursorHold = cursorHold; }
    }

    /** 目前选的游戏。清单被删空或索引越界时自动回到第一个，不要再抛出去让 APP 崩溃。 */
    Profile current() {
        if (profiles.isEmpty()) profiles.add(Profile.defaults("我的游戏"));
        if (selected < 0) selected = 0;
        if (selected >= profiles.size()) selected = profiles.size() - 1;
        return profiles.get(selected);
    }

    /** 手机方向 -> 告诉板子的方向（加上触控方向修正）。 */
    int turn(int rot) { return (rot + (touchTurn >= 0 ? touchTurn : measuredTurn)) & 3; }

    void saveOverlay() {
        prefs.edit().putInt("bubbleSize", bubbleSize).putInt("cursorSize", cursorSize).putInt("cursorFps", cursorFps).putBoolean("opaque", opaque).putFloat("bubbleAlpha", bubbleAlpha)
                .putInt("touchTurn", touchTurn).putInt("measuredTurn", measuredTurn)
                .putFloat("bubbleX", bubbleX).putFloat("bubbleY", bubbleY).apply();
    }

    void setToggle(int code) {
        toggleCode = code;
        save();
    }

    void setCursorHold(boolean hold) {
        cursorHold = hold;
        save();
    }

    void save() {
        try {
            JSONArray a = new JSONArray();
            for (Profile p : profiles) { p.toggleCode = toggleCode; p.cursorHold = cursorHold; a.put(toJson(p)); }   // 新增和复制的游戏也跟著
            prefs.edit().putString("list", a.toString()).putInt("selected", selected).putInt("toggle", toggleCode).putBoolean("cursorHold", cursorHold).apply();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 把全部游戏的键位导出成一份 JSON 文本，用来备份或换手机。 */
    String exportJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("app", "LSR").put("format", 1).put("time", System.currentTimeMillis());
        JSONArray a = new JSONArray();
        for (Profile p : profiles) a.put(toJson(p));
        return o.put("games", a).toString(2);
    }

    /** 追加导入：同名的自动加「(2)」，不覆盖现有键位。返回导入的游戏数量。 */
    int importJson(String text) throws JSONException {
        return commit(plan(text, profiles, toggleCode, cursorHold));
    }

    /** 只解析、不落地：给「导入前确认」的账单用。 */
    Bill plan(String text) throws JSONException {
        return plan(text, profiles, toggleCode, cursorHold);
    }

    static Bill plan(String text, List<Profile> exist, int toggleCode, boolean cursorHold) throws JSONException {
        JSONObject o = new JSONObject(text);
        JSONArray a = o.optJSONArray("games");
        if (a == null) throw new JSONException("不是 LSR 的键位文件");
        if (a.length() > MAX_GAMES) throw new JSONException("这段存档里有 " + a.length() + " 个游戏，一次最多 " + MAX_GAMES + " 个");
        Bill b = new Bill();
        b.before = exist.size();
        for (int i = 0; i < a.length(); i++) {
            JSONObject j = a.getJSONObject(i);
            JSONArray raw = j.optJSONArray("nodes");
            int rawN = raw == null ? 0 : raw.length();
            Profile p = fromJson(j);                                  // 解析时已经按 MAX_NODES 截断
            String base = p.name == null || p.name.trim().isEmpty() ? "导入的游戏" : p.name.trim(), name = base;
            for (int k = 2; has(exist, name) || has(b.games, name); k++) name = base + "(" + k + ")";
            if (!name.equals(base)) b.renamed++;
            p.name = name;
            p.toggleCode = toggleCode;
            p.cursorHold = cursorHold;
            String note = name.equals(base) ? "" : "与现有的重名，改成这个名字";
            if (rawN > p.nodes.size()) {                             // 超过单套上限被截掉的触点，得让用户知道
                String drop = "原 " + rawN + " 个触点，超过单套 " + Profile.MAX_NODES + " 个上限，删掉 " + (rawN - p.nodes.size()) + " 个";
                note = note.isEmpty() ? drop : note + "；" + drop;
                b.dropped += rawN - p.nodes.size();
            }
            b.games.add(p);
            b.notes.add(note);
        }
        b.total = b.before + b.games.size();
        b.over = b.total > MAX_GAMES;
        return b;
    }

    /** 按账单合并落地（账单在上，现有键位不动）。 */
    int commit(Bill b) {
        if (b.games.isEmpty()) return 0;
        if (profiles.size() + b.games.size() > MAX_GAMES) throw new IllegalStateException("游戏太多了，最多 " + MAX_GAMES + " 套，先删几套再导入");
        profiles.addAll(b.games);
        save();
        return b.games.size();
    }

    /** 清掉现有全部键位，换成账单里的这些。调用前请先备份。 */
    int replaceAll(Bill b) {
        profiles.clear();
        profiles.addAll(b.games);
        selected = 0;
        save();
        return b.games.size();
    }

    /** 导入前给用户看的账单。 */
    static final class Bill {
        final List<Profile> games = new ArrayList<>();
        final List<String> notes = new ArrayList<>();       // 与 games 对齐，可能为空串
        int renamed, dropped, before, total;
        boolean over;

        boolean empty() { return games.isEmpty(); }

        String summary() {
            int nodes = 0;
            for (Profile p : games) nodes += p.nodes.size();
            StringBuilder s = new StringBuilder("共 " + games.size() + " 套键位、" + nodes + " 个触点：");
            for (int i = 0; i < games.size() && i < 12; i++) {
                Profile p = games.get(i);
                s.append("\n· ").append(p.name).append("　").append(p.nodes.size()).append(" 个键");
                if (!notes.get(i).isEmpty()) s.append("（").append(notes.get(i)).append("）");
            }
            if (games.size() > 12) s.append("\n· …还有 ").append(games.size() - 12).append(" 套");
            s.append("\n\n现在有 ").append(before).append(" 套。");
            if (over) s.append("合并会变成 ").append(total).append(" 套，超过上限 ").append(MAX_GAMES).append("，只能「替换全部」，或先删几套再导入。");
            else s.append("合并后 ").append(total).append(" 套（上限 ").append(MAX_GAMES).append("）。");
            s.append("\n「替换全部」会清掉现在的 ").append(before).append(" 套，只留这 ").append(games.size()).append(" 套。");
            return s.toString();
        }
    }

    private static boolean has(List<Profile> list, String name) {
        for (Profile p : list) if (name.equals(p.name)) return true;
        return false;
    }

    /** 全部键位压成一段可以贴进聊天窗口的分享码，编解码在 KeyCodec（纯 Java，可单测）。 */
    String exportCode() throws Exception {
        return KeyCodec.encode(exportJson());
    }

    /** 只压一套键位：给「分享这套」用，别人导入后只多这一套。 */
    String exportCode(Profile p) throws Exception {
        JSONObject o = new JSONObject();
        o.put("app", "LSR").put("format", 1).put("time", System.currentTimeMillis());
        o.put("games", new JSONArray().put(toJson(p)));
        return KeyCodec.encode(o.toString(2));
    }

    /** 从分享码导入。允许前后带说明文字，会自动找到 LSR1. 开头那段。 */
    int importCode(String text) throws Exception {
        return importJson(KeyCodec.decode(text));
    }

    static JSONObject toJson(Profile p) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("name", p.name).put("rotation", p.rotation).put("w", p.screenW).put("h", p.screenH).put("toggle", p.toggleCode).put("cursorHold", p.cursorHold);
        o.put("joyOn", p.joyOn).put("joyX", p.joyX).put("joyY", p.joyY).put("joyR", p.joyR);
        JSONArray jc = new JSONArray();
        for (int c : p.joyCodes) jc.put(c);
        o.put("joyCodes", jc).put("sprintOn", p.sprintOn).put("sprintReach", p.sprintReach).put("sprintSize", p.sprintSize).put("sprintAngle", p.sprintAngle).put("sprintToggle", p.sprintToggle).put("cursorSens", p.cursorSens);
        o.put("joyRangeOn", p.joyRangeOn).put("joyRangeX", p.joyRangeX).put("joyRangeY", p.joyRangeY).put("joyRangeW", p.joyRangeW).put("joyRangeH", p.joyRangeH);
        o.put("cursorX", p.cursorX).put("cursorY", p.cursorY);
        o.put("lookOn", p.lookOn).put("lookX", p.lookX).put("lookY", p.lookY).put("lookW", p.lookW).put("lookH", p.lookH);
        o.put("sensX", p.sensX).put("sensY", p.sensY).put("lookMode", p.lookMode).put("touchMs", p.touchMs);
        JSONArray ns = new JSONArray();
        for (Profile.Node n : p.nodes)
            ns.put(new JSONObject().put("type", n.type).put("code", n.code).put("x", n.x).put("y", n.y).put("x2", n.x2).put("y2", n.y2)
                    .put("size", n.size).put("menuR", n.menuR).put("menuSens", n.menuSens)
                    .put("mode", n.mode).put("holdMs", n.holdMs).put("repeatMs", n.repeatMs).put("radius", n.radius).put("bagHold", n.bagHold).put("stopRun", n.stopRun)
                    .put("swipeMs10", n.swipeMs10).put("curve", n.curve)
                    .put("swipeMs10b", n.swipeMs10b).put("curveB", n.curveB).put("swipeMode", n.swipeMode));
        return o.put("nodes", ns);
    }

    static Profile fromJson(JSONObject o) throws JSONException {
        Profile p = new Profile();
        p.name = o.optString("name", "导入的游戏");
        p.rotation = o.optInt("rotation", 0);
        p.screenW = Math.max(1, o.optInt("w", 1080)); p.screenH = Math.max(1, o.optInt("h", 2340));
        p.toggleCode = o.optInt("toggle", 96);
        p.cursorHold = o.optBoolean("cursorHold", false);
        p.joyOn = o.optBoolean("joyOn", true);
        p.joyX = (float) o.optDouble("joyX", p.joyX); p.joyY = (float) o.optDouble("joyY", p.joyY); p.joyR = (float) o.optDouble("joyR", p.joyR);
        JSONArray jc = o.optJSONArray("joyCodes");
        for (int i = 0; i < 4; i++) if (jc != null && i < jc.length()) p.joyCodes[i] = jc.optInt(i, p.joyCodes[i]);
        p.sprintOn = o.optBoolean("sprintOn", false);    // 旧存档没有这两项
        p.sprintReach = Math.max(1.1f, Math.min(8f, (float) o.optDouble("sprintReach", 2.8)));
        p.sprintSize = Math.max(0, Math.min(.3f, (float) o.optDouble("sprintSize", 0)));
        p.sprintAngle = Math.max(0, Math.min(80, o.optInt("sprintAngle", 45)));
        p.sprintToggle = o.optBoolean("sprintToggle", false);    // APP 2.6.5 新增
        p.cursorSens = Profile.snapCursorSens((float) o.optDouble("cursorSens", 1));   // APP 2.6.6 新增
        // 以下是 APP 2.0 新增，旧存档用默认值
        p.cursorX = (float) o.optDouble("cursorX", .5); p.cursorY = (float) o.optDouble("cursorY", .5);
        p.joyRangeOn = o.optBoolean("joyRangeOn", false);                // 以下是 APP 2.2 新增
        p.joyRangeX = (float) o.optDouble("joyRangeX", p.joyRangeX); p.joyRangeY = (float) o.optDouble("joyRangeY", p.joyRangeY);
        p.joyRangeW = (float) o.optDouble("joyRangeW", p.joyRangeW); p.joyRangeH = (float) o.optDouble("joyRangeH", p.joyRangeH);
        p.lookOn = o.optBoolean("lookOn", true);
        p.lookX = (float) o.optDouble("lookX", p.lookX); p.lookY = (float) o.optDouble("lookY", p.lookY);
        p.lookW = (float) o.optDouble("lookW", p.lookW); p.lookH = (float) o.optDouble("lookH", p.lookH);
        p.sensX = (float) o.optDouble("sensX", p.sensX); p.sensY = (float) o.optDouble("sensY", p.sensY);
        p.lookMode = o.optInt("lookMode", 0);            // 旧存档没有这一项
        p.touchMs = Math.max(0, Math.min(20, o.optInt("touchMs", 0)));
        JSONArray ns = o.optJSONArray("nodes");
        if (ns == null) ns = new JSONArray();
        for (int i = 0; i < Math.min(ns.length(), Profile.MAX_NODES); i++) {      // 上限和固件一致，防止别人的文件塞爆
            JSONObject j = ns.getJSONObject(i);
            Profile.Node n = new Profile.Node(j.optInt("type", Profile.HOLD), j.optInt("code", 0),
                    (float) j.optDouble("x", .5), (float) j.optDouble("y", .5));
            n.x2 = (float) j.optDouble("x2", n.x2); n.y2 = (float) j.optDouble("y2", n.y2);
            n.size = (float) j.optDouble("size", Profile.SIZE);
            n.menuR = (float) j.optDouble("menuR", .2); n.menuSens = (float) j.optDouble("menuSens", 1);
            n.mode = Math.max(0, Math.min(3, j.optInt("mode", Profile.MODE_HOLD)));
            n.holdMs = Math.max(0, Math.min(5000, j.optInt("holdMs", 0)));
            n.repeatMs = Math.max(Profile.REPEAT_MIN, Math.min(5000, j.optInt("repeatMs", 100)));
            n.radius = Math.max(1, Math.min(255, j.optInt("radius", Profile.RADIUS)));
            n.bagHold = j.optBoolean("bagHold", false);           // APP 2.6.5 新增
            n.stopRun = j.optBoolean("stopRun", false);           // APP 2.9.1 新增
            n.swipeMs10 = Math.max(0, Math.min(255, j.optInt("swipeMs10", n.swipeMs10)));   // APP 2.0.3 新增
            n.curve = Math.max(-8, Math.min(8, j.optInt("curve", n.curve)));
            n.swipeMs10b = Math.max(0, Math.min(255, j.optInt("swipeMs10b", n.swipeMs10b)));   // APP 2.0.8 新增：B 轨迹
            n.curveB = Math.max(-8, Math.min(8, j.optInt("curveB", n.curveB)));
            n.swipeMode = Math.max(0, Math.min(3, j.optInt("swipeMode", n.swipeMode)));
            p.nodes.add(n);
        }
        return p;
    }

    private static float f(JSONObject o, String k) throws JSONException { return (float) o.getDouble(k); }

    // ------------------------------------------------------------ 轮盘手势模型（所有游戏共用，存在 "hand" 偏好设定）

    static Hand loadHand(android.content.Context c) {
        String v = c.getSharedPreferences("hand", 0).getString("model", null);
        if (v == null) return null;
        try {
            Hand h = Hand.fromBytes(java.util.Base64.getDecoder().decode(v));
            if (h != null) h.setPaths(c.getSharedPreferences("hand", 0).getString("paths", null));
            return h;
        } catch (IllegalArgumentException e) { return null; }
    }

    static void saveHand(android.content.Context c, Hand h) {
        android.content.SharedPreferences.Editor e = c.getSharedPreferences("hand", 0).edit();
        if (h == null) e.remove("model").remove("paths");
        else e.putString("model", java.util.Base64.getEncoder().encodeToString(h.toBytes())).putString("paths", h.paths());
        e.apply();
    }
}
