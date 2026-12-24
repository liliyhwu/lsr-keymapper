package com.lsr.keymapper;

import org.json.JSONArray;
import org.json.JSONObject;

/** 键位 JSON 层的测试：导出/导入用的 toJson、fromJson 能不能对上，能不能容忍残缺文件。 */
public class JsonCheck {
    private static int pass, fail;

    private static void check(String name, boolean ok, String detail) {
        if (ok) { pass++; System.out.println("PASS  " + name + (detail.isEmpty() ? "" : "  " + detail)); }
        else { fail++; System.out.println("FAIL  " + name + "  " + detail); }
    }

    private static boolean near(float a, float b) { return Math.abs(a - b) < 1e-4f; }

    public static void main(String[] args) throws Exception {
        // 1. toJson -> fromJson 往返：字段和节点都要对上
        Profile p = Profile.defaults("我的游戏");
        p.rotation = 1;
        p.screenW = 1260;
        p.screenH = 2800;
        p.nodes.clear();
        Profile.Node n = new Profile.Node(Profile.HOLD, 65, .12f, .86f);
        n.radius = 8;
        n.mode = Profile.MODE_REPEAT;
        n.repeatMs = 120;
        p.nodes.add(n);
        Profile.Node s = new Profile.Node(Profile.SWIPE, 66, .7f, .2f);
        s.x2 = .7f;
        s.y2 = .6f;
        s.swipeMs10 = 15;
        s.curve = -6;
        p.nodes.add(s);

        Profile back = Store.fromJson(Store.toJson(p));
        check("名称一致", "我的游戏".equals(back.name), back.name);
        check("方向一致", back.rotation == 1, "rotation=" + back.rotation);
        check("分辨率一致", back.screenW == 1260 && back.screenH == 2800, back.screenW + "x" + back.screenH);
        check("节点数一致", back.nodes.size() == 2, "nodes=" + back.nodes.size());
        boolean nodeOk = back.nodes.size() == 2
                && back.nodes.get(0).code == 65 && near(back.nodes.get(0).x, .12f) && near(back.nodes.get(0).y, .86f)
                && back.nodes.get(0).radius == 8 && back.nodes.get(0).mode == Profile.MODE_REPEAT && back.nodes.get(0).repeatMs == 120;
        check("普通键字段一致", nodeOk, "");
        boolean swipeOk = back.nodes.size() == 2 && back.nodes.get(1).type == Profile.SWIPE && near(back.nodes.get(1).y2, .6f);
        check("滑动键字段一致", swipeOk, "");
        boolean swipeSlide = back.nodes.size() == 2 && back.nodes.get(1).swipeMs10 == 15 && back.nodes.get(1).curve == -6;
        check("滑动时长与弯曲不丢", swipeSlide, "swipeMs10=" + back.nodes.get(1).swipeMs10 + " curve=" + back.nodes.get(1).curve);   // 2.0.3 起

        // 2. 残缺 JSON 不能整份报废（手改文件、别的版本导出的都会缺字段）
        Profile bare = Store.fromJson(new JSONObject("{\"name\":\"只有名字\"}"));
        check("只给名字也能解析", "只有名字".equals(bare.name) && bare.screenW > 0 && bare.nodes.isEmpty(),
                bare.screenW + "x" + bare.screenH);
        Profile empty = Store.fromJson(new JSONObject("{}"));
        check("空对象也能解析", empty.name != null && empty.nodes.isEmpty(), "name=" + empty.name);

        // 3. 节点过多要截到固件上限，不能塞爆
        JSONObject many = new JSONObject("{\"name\":\"超多\"}");
        JSONArray arr = new JSONArray();
        for (int i = 0; i < 60; i++) arr.put(new JSONObject().put("type", 1).put("code", 65).put("x", .5).put("y", .5));
        many.put("nodes", arr);
        Profile cut = Store.fromJson(many);
        check("节点截到 40 个", cut.nodes.size() == Profile.MAX_NODES, "nodes=" + cut.nodes.size());

        // 4. 落点随机半径要落在固件认的范围里（0 会被当成默认，越界要夹住）
        JSONObject bad = new JSONObject("{\"name\":\"越界\",\"nodes\":[{\"type\":1,\"code\":65,\"radius\":0},{\"type\":1,\"code\":66,\"radius\":999}]}");
        Profile clamped = Store.fromJson(bad);
        check("半径 0 抬到 1", clamped.nodes.get(0).radius == 1, "radius=" + clamped.nodes.get(0).radius);
        check("半径 999 夹到 255", clamped.nodes.get(1).radius == 255, "radius=" + clamped.nodes.get(1).radius);

        // 5. 导出里必须有 fromJson 需要的全部字段（防止以后改了 toJson 忘了 fromJson）
        JSONObject one = Store.toJson(Profile.defaults("检查"));
        String[] must = {"name", "rotation", "w", "h", "toggle", "joyOn", "joyX", "joyY", "joyR", "joyCodes",
                "lookOn", "lookX", "lookY", "lookW", "lookH", "sensX", "sensY", "nodes", "joyRangeOn", "sprintToggle", "touchMs"};
        StringBuilder missing = new StringBuilder();
        for (String k : must) if (!one.has(k)) missing.append(k).append(' ');
        check("导出包含全部关键字段", missing.length() == 0, missing.length() == 0 ? "" : "缺：" + missing);

        // 6. 导入后的键位能不能按固件格式写进板子（写盘字节的往返）
        byte[] wireBytes = back.toBytes();
        Profile wire = Profile.fromBytes(wireBytes);
        boolean wireOk = wire != null && wire.nodes.size() == back.nodes.size()
                && wire.nodes.get(0).radius == 8 && near(wire.nodes.get(1).y2, .6f);
        check("键位字节格式往返一致（写 S3-B 用）", wireOk, wireBytes.length + " 字节");

        // 7. 导出的 JSON 能被 KeyCodec 走一圈还原
        String json = Store.toJson(p).toString();
        String code = KeyCodec.encode(json);
        check("键位 JSON 过分享码往返一致", json.equals(KeyCodec.decode(code)), "码长 " + code.length());

        System.out.println("\n通过 " + pass + " 项，失败 " + fail + " 项");
        if (fail > 0) throw new AssertionError("有 " + fail + " 项没过");
    }
}
