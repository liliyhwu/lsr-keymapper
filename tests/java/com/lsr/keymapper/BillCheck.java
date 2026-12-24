package com.lsr.keymapper;
import org.json.*;
import java.util.*;

public class BillCheck {
  static int pass, fail;
  static void ok(String name, boolean c, String extra) {
    if (c) { pass++; System.out.println("  ✓ " + name); }
    else { fail++; System.out.println("  ✗ " + name + (extra.isEmpty() ? "" : " → " + extra)); }
  }
  static String doc(String... names) throws Exception {
    JSONObject o = new JSONObject();
    JSONArray gs = new JSONArray();
    for (String n : names) {
      JSONArray ns = new JSONArray();
      for (int i = 0; i < 5; i++) ns.put(new JSONObject().put("type", 1).put("code", 10 + i).put("x", .5).put("y", .5));
      gs.put(new JSONObject().put("name", n).put("nodes", ns));
    }
    return o.put("app", "LSR").put("format", 1).put("games", gs).toString();
  }
  static String many(String n, int keys) throws Exception {
    JSONArray ns = new JSONArray();
    for (int i = 0; i < keys; i++) ns.put(new JSONObject().put("type", 1).put("code", 10).put("x", .5).put("y", .5));
    JSONObject o = new JSONObject();
    o.put("games", new JSONArray().put(new JSONObject().put("name", n).put("nodes", ns)));
    return o.toString();
  }
  static List<Profile> existing(String... names) {
    List<Profile> l = new ArrayList<>();
    for (String n : names) { Profile p = new Profile(); p.name = n; l.add(p); }
    return l;
  }

  public static void main(String[] a) throws Exception {
    List<Profile> ex = existing("攻防", "训练场");

    // 1 基本账单
    Store.Bill b = Store.plan(doc("新图", "攻防"), ex, 96, false);
    ok("套数=2", b.games.size() == 2, "" + b.games.size());
    ok("重名改名为 攻防(2)", b.games.get(1).name.equals("攻防(2)"), b.games.get(1).name);
    ok("renamed=1", b.renamed == 1, "" + b.renamed);
    ok("total=4", b.total == 4, "" + b.total);
    ok("不超上限", !b.over, "");
    ok("账单写明套数", b.summary().contains("共 2 套键位"), b.summary());
    ok("账单写明改名原因", b.summary().contains("与现有的重名"), b.summary());
    ok("不改动现有清单", ex.size() == 2, "" + ex.size());

    // 2 同批内重名
    Store.Bill b2 = Store.plan(doc("同", "同"), existing(), 96, false);
    ok("同批重名 → 同(2)", b2.games.get(1).name.equals("同(2)"), b2.games.get(1).name);
    ok("renamed=1", b2.renamed == 1, "" + b2.renamed);

    // 3 触点超上限
    Store.Bill b3 = Store.plan(many("灌爆", 50), existing(), 96, false);
    ok("截到 40 个", b3.games.get(0).nodes.size() == Profile.MAX_NODES, "" + b3.games.get(0).nodes.size());
    ok("dropped=10", b3.dropped == 10, "" + b3.dropped);
    ok("账单写明删掉 10 个", b3.summary().contains("删掉 10 个"), b3.summary());
    ok("不超上限", !b3.over, "");

    // 4 合并会超上限
    String[] sixty = new String[60];
    for (int i = 0; i < 60; i++) sixty[i] = "游戏" + i;
    Store.Bill b4 = Store.plan(doc("新的"), existing(sixty), 96, false);
    ok("over=true", b4.over, "");
    ok("账单提示只能替换", b4.summary().contains("只能「替换全部」"), b4.summary());
    ok("total=61", b4.total == 61, "" + b4.total);

    // 5 空存档 / 坏数据
    ok("空 games → empty", Store.plan("{\"games\":[]}", existing(), 96, false).empty(), "");
    boolean threw = false;
    try { Store.plan("{\"foo\":1}", existing(), 96, false); } catch (JSONException e) { threw = true; }
    ok("不是键位文件 → 报错", threw, "");
    threw = false;
    try { Store.plan("乱码", existing(), 96, false); } catch (JSONException e) { threw = true; }
    ok("乱码 → 报错", threw, "");
    threw = false;
    try {
      JSONArray big = new JSONArray();
      for (int i = 0; i < 61; i++) big.put(new JSONObject().put("name", "x"));
      Store.plan(new JSONObject().put("games", big).toString(), existing(), 96, false);
    } catch (JSONException e) { threw = true; }
    ok("超过 60 套 → 报错", threw, "");

    // 6 名字空白
    Store.Bill b6 = Store.plan(doc("   "), existing(), 96, false);
    ok("空白名 → 导入的游戏", b6.games.get(0).name.equals("导入的游戏"), b6.games.get(0).name);

    // 7 分享码要能走到账单（1.2.4 的 bug：整段 LSR1. 直接丢给 JSONObject，点导入只弹一句读不出来）
    String code = KeyCodec.encode(doc("攻防", "新图"));
    Store.Bill b7 = Store.plan(KeyCodec.decode(code), ex, 96, false);
    ok("分享码解码后能出账单", b7.games.size() == 2 && b7.renamed == 1, b7.summary());
    ok("分享码前后夹字也能解", KeyCodec.decode("给你\n" + code + "\n就这样").contains("games"), "");
    ok("文件导入的纯 JSON 不受影响", Store.plan(doc("甲"), ex, 96, false).games.size() == 1, "");
    boolean bad = false;
    try { Store.plan(KeyCodec.decode(code.substring(0, code.length() - 20)), ex, 96, false); }
    catch (IllegalArgumentException e) { bad = e.getMessage().contains("不完整"); }
    ok("截断的分享码仍然报不完整", bad, "");

    System.out.println("\n" + pass + " 过 / " + fail + " 挂");
    if (fail > 0) System.exit(1);
  }
}
