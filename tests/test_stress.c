// 壓力與流暢度測試：長時間亂按、連按、切換鍵位，每一步都檢查不變量，
// 另外量「一次動作接下一次」的空檔、單幀位移、A/B 分配與每毫秒的耗時。
// 不變量（任何一步都不能破）：
//   1. 觸點座標必須是有限數且在 0..1
//   2. 每個觸點的 slot 只能被一個節點佔用；touch.down 的 slot 一定被某個節點佔著
//   3. 放開全部按鍵一段時間後，不能有殘留手指
//   4. 滑動鍵單幀位移不超過上限、終點誤差在容許範圍
#include <assert.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "../common/mapper/mapper.h"

#define NODES 10
static profile_t P;
static mapper_t M;
static kmlink_state_t S;
static uint32_t now;
static long bad_coord, bad_slot, bad_finite, stuck;

static void reset(void)
{
    memset(&M, 0, sizeof M); memset(&S, 0, sizeof S); now = 100;
    mapper_init(&M);
    for (int i = 0; i < MAPPER_SLOTS; i++) assert(!M.touch[i].down);
}

static int downs(void) { int c = 0; for (int i = 0; i < MAPPER_SLOTS; i++) c += M.touch[i].down; return c; }

static void check_invariants(void)
{
    int owner[MAPPER_SLOTS];
    for (int i = 0; i < MAPPER_SLOTS; i++) owner[i] = -1;
    for (int i = 0; i < PROFILE_MAX_NODES; i++) {
        int8_t s = M.node[i].slot;
        if (s < 0) continue;
        assert(s < MAPPER_SLOTS);
        if (owner[s] >= 0) bad_slot++;
        owner[s] = i;
    }
    for (int s = 0; s < MAPPER_SLOTS; s++) {
        touch_t t = M.touch[s];
        if (!isfinite(t.x) || !isfinite(t.y)) bad_finite++;
        else if (t.x < -.001f || t.x > 1.001f || t.y < -.001f || t.y > 1.001f) { bad_coord++; printf("坐标越界 %.3f,%.3f\n", t.x, t.y); }
        if (t.down && owner[s] < 0 && s != 0 && s != 1) bad_slot++;   // 0 摇杆、1 视角是内部状态，不挂在节点上
    }
}

static void step(int n)
{
    while (n--) { mapper_step(&M, &P, &S, ++now); check_invariants(); }
}

// 一個「整套」鍵位：搖桿、視角、一般鍵、切換鍵、兩條滑動鍵（自動／隨機）、多功能、背包、連點
static void build(void)
{
    memset(&P, 0, sizeof P);
    P.rotation = 1; P.toggle_code = 0x35; P.cursor_sens = 256;
    P.screen_w = 2400; P.screen_h = 1080;
    P.joy_up = 0x1A; P.joy_left = 0x04; P.joy_down = 0x16; P.joy_right = 0x07;
    P.joy_x = 0x3000; P.joy_y = 0x7000; P.joy_r = 0x2200;
    P.look_x = 0x3000; P.look_y = 0x0800; P.look_w = 0x4800; P.look_h = 0x7000;
    P.sens_x = 256; P.sens_y = 256; P.look_mode = LOOK_SINGLE;
    P.cursor_x = 32768; P.cursor_y = 32768; P.sprint_angle = 45;
    int i = 0;
    P.nodes[i++] = (profile_node_t){.type = NODE_HOLD, .code = 0x2C, .x = 40000, .y = 60000, .radius = 5};
    P.nodes[i++] = (profile_node_t){.type = NODE_TOGGLE, .code = 0xE1, .x = 50000, .y = 60000, .radius = 5};
    P.nodes[i++] = (profile_node_t){.type = NODE_SWIPE, .code = 0x14, .x = 20000, .y = 50000, .x2 = 30000, .y2 = 60000, .radius = 5,
                                    .swipe_ms10 = 18, .curve = -3, .swipe_ms10_b = 26, .curve_b = 6, .swipe_mode = SW_AUTO};
    P.nodes[i++] = (profile_node_t){.type = NODE_SWIPE, .code = 0x15, .x = 25000, .y = 30000, .x2 = 60000, .y2 = 40000, .radius = 5,
                                    .swipe_ms10 = 14, .curve = 0, .swipe_ms10_b = 20, .curve_b = -5, .swipe_mode = SW_RANDOM};
    P.nodes[i++] = (profile_node_t){.type = NODE_MENU, .code = 0x09, .x = 60000, .y = 20000, .x2 = 8000, .y2 = 256, .radius = 5};
    P.nodes[i++] = (profile_node_t){.type = NODE_BAG, .code = 0x2B, .x = 55000, .y = 8000, .x2 = 9000, .y2 = 2000, .radius = 5, .flags = NF_BAG_HOLD};
    P.nodes[i++] = (profile_node_t){.type = NODE_HOLD, .code = 0x12, .x = 60000, .y = 60000, .radius = 5, .flags = NF_REPEAT, .repeat_ms = 90};
    P.nodes[i++] = (profile_node_t){.type = NODE_HOLD, .code = 0x2D, .x = 15000, .y = 20000, .radius = 8, .flags = NF_TAP_PRESS | NF_HOLD_FIRST, .hold_ms = 150};
    P.node_count = i;
}

// 連按：兩次滑動之間的接手空檔、終點誤差、單幀位移
static void test_chain(void)
{
    reset();
    const profile_node_t *n = &P.nodes[2];
    float ex = n->x2 / 65535.f, ey = n->y2 / 65535.f;
    int starts = 0, worst_gap = 0; float worst_err = 0, worst_step = 0;
    for (int k = 0; k < 200; k++) {
        S.keys[0] = 0x14;                                     // 按下：這一步就要開始滑
        mapper_step(&M, &P, &S, ++now); check_invariants();
        int wait = 0;
        while (M.node[2].slot < 0 && wait++ < 8) { mapper_step(&M, &P, &S, ++now); check_invariants(); }
        assert(wait < 8);
        starts++;
        float lx = 0, ly = 0; int had = 0;
        for (int t = 0; t < 400 && M.node[2].slot >= 0; t++) {
            mapper_step(&M, &P, &S, ++now); check_invariants();
            touch_t q = M.touch[2];
            if (had) { float d = hypotf(q.x - lx, q.y - ly); if (d > worst_step) worst_step = d; }
            lx = q.x; ly = q.y; had = 1;
        }
        assert(M.node[2].slot < 0);                            // 一定會結束
        touch_t q = M.touch[2];
        float err = hypotf(q.x - ex, q.y - ey);
        if (err > worst_err) worst_err = err;
        // 放開、立刻再按：量接手空檔
        S.keys[0] = 0; mapper_step(&M, &P, &S, ++now);
        S.keys[0] = 0x14;
        int gap = 0;
        mapper_step(&M, &P, &S, ++now); check_invariants();
        while (M.node[2].slot < 0 && gap++ < 40) { mapper_step(&M, &P, &S, ++now); check_invariants(); }
        if (gap > worst_gap) worst_gap = gap;
        S.keys[0] = 0; step(2);
    }
    printf("连按 200 次：终点误差最大 %.2f%% 屏、单帧位移最大 %.4f、接手空档最多 %d 帧\n",
           worst_err * 100, worst_step, worst_gap);
    assert(starts == 200 && worst_err < .01f && worst_step < .018f && worst_gap <= 1);
}

// 滑到一半放開再按：不能吞掉這次按下，要從目前位置接著走，且看不出跳格
static void test_repress(void)
{
    reset();
    const profile_node_t *n = &P.nodes[2];
    float ex = n->x2 / 65535.f, ey = n->y2 / 65535.f;
    float lx = 0, ly = 0; int had = 0, pdown = 0; float worst = 0;
    int cont = 0;
    for (int k = 0; k < 100; k++) {
        S.keys[0] = 0x14; mapper_step(&M, &P, &S, ++now);
        for (int t = 0; t < 40; t++) {                          // 走一小段就放開再按（比一次滑動短）
            mapper_step(&M, &P, &S, ++now);
            touch_t q = M.touch[2];
            // 只量「同一根手指按著」的連續位移；抬起再按是新的手勢，不算跳格
            if (had && pdown && q.down) { float d = hypotf(q.x - lx, q.y - ly); if (d > worst) worst = d; }
            lx = q.x; ly = q.y; had = 1; pdown = q.down;
        }
        S.keys[0] = 0; mapper_step(&M, &P, &S, ++now);
        S.keys[0] = 0x14;
        int before = M.node[2].slot >= 0;
        mapper_step(&M, &P, &S, ++now);
        if (before) {                                           // 上一趟還在走 → 必須接著走，不能被吞
            assert(M.node[2].slot >= 0);
            cont++;
        }
        for (int t = 0; t < 400 && M.node[2].slot >= 0; t++) {
            mapper_step(&M, &P, &S, ++now);
            touch_t q = M.touch[2];
            if (had && pdown && q.down) { float d = hypotf(q.x - lx, q.y - ly); if (d > worst) worst = d; }
            lx = q.x; ly = q.y; had = 1; pdown = q.down;
        }
        S.keys[0] = 0; step(6);
    }
    touch_t q = M.touch[2];
    printf("半途重按 100 次：接着走 %d 次、单帧位移最大 %.4f、最后位置误差 %.2f%%\n",
           cont, worst, hypotf(q.x - ex, q.y - ey) * 100);
    assert(cont == 100);                                       // 每次重按都在上一趟没走完时接手
    assert(worst < .018f && hypotf(q.x - ex, q.y - ey) < .01f);
}

// A/B 隨機：分配要接近一半、不能連續同一條、時長要對得上
static void test_random(void)
{
    reset();
    int a = 0, b = 0, prev = -1, same = 0;
    for (int k = 0; k < 400; k++) {
        S.keys[0] = 0x15; mapper_step(&M, &P, &S, ++now);
        int t = M.node[3].last_track;
        if (t) b++; else a++;
        if (t == prev) same++;
        prev = t;
        for (int i = 0; i < 400 && M.node[3].slot >= 0; i++) mapper_step(&M, &P, &S, ++now);
        S.keys[0] = 0; step(6);
    }
    printf("A/B 轮流 400 次：A %d、B %d、连续重复 %d 次\n", a, b, same);
    assert(!same && abs(a - b) <= 1);
}

// 長時間亂按：所有按鍵一起亂切，檢查不變量、殘留手指、耗時
static void test_soak(void)
{
    reset();
    unsigned seed = 12345;
    srand(seed);
    clock_t t0 = clock();
    const int steps = 600000;                                 // 模擬 10 分鐘
    for (int i = 0; i < steps; i++) {
        if (i % 3 == 0) {
            S.keys[0] = (rand() % 8) ? 0x14 : 0;
            S.keys[1] = (rand() % 6) ? 0x15 : 0;
            S.keys[2] = (rand() % 4) ? 0x2C : 0;
            S.keys[3] = (rand() % 30) ? 0 : 0xE1;
            S.x += rand() % 81 - 40; S.y += rand() % 41 - 20;
            S.buttons = (rand() % 5) ? 0 : (rand() & 3);
            if (rand() % 500 == 0) S.wheel += rand() % 5 - 2;
            if (rand() % 900 == 0) S.session++;              // S3-A 重啟
            if (rand() % 1200 == 0) mapper_release(&M);      // 斷線／換設定
        }
        mapper_step(&M, &P, &S, ++now);
        check_invariants();
    }
    double ms = 1000.0 * (clock() - t0) / CLOCKS_PER_SEC;
    S.keys[0] = S.keys[1] = S.keys[2] = S.keys[3] = 0; S.buttons = 0;
    step(600);                                                // 放開後 0.6 秒
    for (int i = 0; i < PROFILE_MAX_NODES; i++) if (M.node[i].slot >= 0) stuck++;
    for (int s = 0; s < MAPPER_SLOTS; s++) if (M.touch[s].down) stuck++;
    printf("长时间乱按 %d 步（10 分钟）：耗时 %.0f ms，约 %.3f ms/步；越界 %ld、坐标非有限 %ld、槽位冲突 %ld、残留 %ld\n",
           steps, ms, ms / steps, bad_coord, bad_finite, bad_slot, stuck);
    assert(!stuck && !bad_finite && !bad_slot && !bad_coord);
    assert(ms / steps < .05);                                 // 每毫秒一步要远低于 1 ms
}

// 轉視角與滑動同時：視角手指不能被滑動搶走、不能停頓；四種觸點一起跑也不能衝突
static void test_concurrent(void)
{
    reset();
    float lx = 0, ly = 0; int had = 0, stalls = 0, moving = 0, settle = 0, prev_down = 0;
    for (int k = 0; k < 100; k++) {
        S.x += 6; S.y += 2;                                    // 鼠標持續推視角
        S.keys[2] = 0x2C;                                      // 同時按住一個普通鍵
        mapper_step(&M, &P, &S, ++now); check_invariants();
        if (k % 20 == 0) S.keys[0] = 0x14;                      // 每 20ms 起一段滑動
        if (k % 20 == 10) S.keys[0] = 0;
        touch_t q = M.touch[1];
        // 视点手指刚按下（要停 4ms 稳定）和刚到边界换手的那几帧本来就不动，不算卡顿
        if (q.down && !prev_down) settle = 8;
        if (settle) settle--;
        if (had && q.down && !settle) { moving++; if (hypotf(q.x - lx, q.y - ly) < .0002f) stalls++; }
        prev_down = q.down;
        if (q.down) { lx = q.x; ly = q.y; had = 1; }
        // 滑動進行中，視角手指必須還在（不能被滑動鍵用掉或打斷）
        if (M.node[2].slot >= 0) assert(M.touch[M.look_slot].down || M.look_lifting);
    }
    S.keys[0] = S.keys[2] = 0; step(5);
    printf("转视角 + 滑动 + 按键同时：%d 帧里视点停顿 %d 帧\n", moving, stalls);
    printf("去掉起步/换手帧后：%d 帧里没跟上 %d 帧\n", moving, stalls);
    assert(stalls == 0);                                       // 稳定按住期间必须每一帧都跟手
    // 手指位不够时（iOS 只留 6 格、还要垫一根）按键不能丢：等手指空出来要补按
    profile_t P2 = P;
    P2.node_count = 5;
    for (int i = 0; i < 5; i++) P2.nodes[i] = (profile_node_t){.type = NODE_HOLD, .code = (uint8_t)(0x21 + i), .x = (uint16_t)(20000 + 8000 * i), .y = 40000, .radius = 5};
    reset(); M.slot_limit = 5;                                 // 只能用 2..4 三格
    for (int i = 0; i < 5; i++) S.keys[i] = (uint8_t)(0x21 + i);
    for (int i = 0; i < 200; i++) { mapper_step(&M, &P2, &S, ++now); check_invariants(); }
    int down = 0;
    for (int s = 0; s < MAPPER_SLOTS; s++) down += M.touch[s].down;
    assert(down == 3);                                         // 先按到三根，其他的排队
    S.keys[0] = 0;
    for (int i = 0; i < 60; i++) { mapper_step(&M, &P2, &S, ++now); check_invariants(); }
    down = 0; for (int s = 0; s < MAPPER_SLOTS; s++) down += M.touch[s].down;
    assert(down == 3);                                         // 排队的马上补上，不用重新按
    int pressed = 0;
    for (int i = 0; i < 5; i++) if (M.node[i].slot >= 0) pressed++;
    assert(pressed == 3);
    for (int i = 1; i < 5; i++) S.keys[i] = 0;
    for (int i = 0; i < 200; i++) { mapper_step(&M, &P2, &S, ++now); check_invariants(); }
    for (int s = 0; s < MAPPER_SLOTS; s++) assert(!M.touch[s].down);
    printf("手指位不够时排队补按正常\n");
}

// 切換鍵位、換手機：中途換檔不能留下手指、不能讓舊節點狀態帶到新檔
static void test_switch(void)
{
    reset();
    for (int k = 0; k < 50; k++) {
        S.keys[0] = 0x14; S.keys[1] = 0x15; S.x += 30;
        step(1 + rand() % 60);
        mapper_release(&M);                                   // 換鍵位／進入編輯：當下必須全部抬起
        for (int s = 0; s < MAPPER_SLOTS; s++) assert(!M.touch[s].down);
        for (int i = 0; i < PROFILE_MAX_NODES; i++) assert(M.node[i].slot < 0);
        S.keys[0] = S.keys[1] = 0; step(60);
        for (int s = 0; s < MAPPER_SLOTS; s++) assert(!M.touch[s].down);   // 放開後不留手指
    }
    // 換成一份更小的鍵位（節點數變少），舊 index 的狀態不能影響新檔
    profile_t small = P; small.node_count = 2;
    for (int k = 0; k < 20; k++) {
        S.keys[0] = 0x14; step(5);
        mapper_release(&M);
        mapper_step(&M, &small, &S, ++now);
        step(5);
    }
    S.keys[0] = 0; step(900);                                 // 覆盖视角 300ms 停手抬起
    for (int s = 0; s < MAPPER_SLOTS; s++)
        if (M.touch[s].down) printf("残留 slot %d: %.3f,%.3f\n", s, M.touch[s].x, M.touch[s].y);
    for (int s = 0; s < MAPPER_SLOTS; s++) assert(!M.touch[s].down);
    printf("换档 70 次：没有残留手指\n");
}

// 四档轮盘风格：推盘期间鼠标视角必须仍被消费，松开后不留触点（防移植回退：
// 非经典档 human 引擎不得打断视角通道、不得误占视角槽、不得残留卡住触点）
static void test_look_styles(void)
{
    for (int s = 0; s < 4; s++) {
        reset();
        M.joy_style = (uint8_t)s;
        M.joy_tune_custom = true;
        M.joy_tune = joy_preset_tune((uint8_t)s);
        S.keys[0] = 0x1A;                       // 推方向轮盘（前进/疾跑）
        int look_down = 0;
        for (int i = 0; i < 120; i++) {
            S.x += 8; S.y += 3;
            mapper_step(&M, &P, &S, ++now);
            check_invariants();
            if (M.touch[M.look_slot].down) look_down++;
        }
        S.keys[0] = 0;
        for (int i = 0; i < 320; i++) { mapper_step(&M, &P, &S, ++now); check_invariants(); }  // 停鼠标，等视角 idle 超时抬起
        for (int q = 0; q < MAPPER_SLOTS; q++) {
            if (M.touch[q].down) printf("  残留 slot %d style=%d: %.3f,%.3f\n", q, s, M.touch[q].x, M.touch[q].y);
            assert(!M.touch[q].down);   // 松开无残留
        }
        assert(look_down > 0);                                               // 视角不能被完全掐断
    }
    printf("四档轮盘风格：推盘期间视角均正常、松开无残留\n");
}

// 三指防误触护栏（对齐上游固件 2026121910）：安卓手机满 3 指会进入系统三指手势（截图／分屏／缩放），
// 一旦检测到「手指按住单方向持续大幅游走 / 甩鼠标把轮盘指一起拉扯」，系统直接 ACTION_CANCEL 取消全部触点。
// 验证三档 human 轮盘：稳稳按住时微颤收敛（<10.5px）、甩鼠标不再拉扯轮盘指（<7px）、放方向键当拍即抬、视角仍跟手。
static void test_three_finger_guard(void)
{
    for (int st = JOY_CRISP; st <= JOY_DEEP; st++) {
        // a) 单指按住 W：推出峰值速度温和（<3.2 px/ms），稳态偏移收敛在 10.5px 内（远小于 Android 24px touchSlop）
        reset(); M.joy_style = (uint8_t)st; M.joy_tune_custom = true; M.joy_tune = joy_preset_tune((uint8_t)st);
        M.offset_seed = 202612190u + (uint32_t)st;
        S.keys[0] = 0x1A;
        float peak = 0; touch_t prev = M.touch[0];
        for (int i = 0; i < 260; i++) {
            mapper_step(&M, &P, &S, ++now); check_invariants();
            if (prev.down && M.touch[0].down) {
                float v = hypotf((M.touch[0].x - prev.x) * P.screen_w, (M.touch[0].y - prev.y) * P.screen_h);
                if (v > peak) peak = v;
            }
            prev = M.touch[0];
        }
        assert(peak < 3.2f);
        float ax = M.touch[0].x * P.screen_w, ay = M.touch[0].y * P.screen_h, disp = 0;
        for (int i = 0; i < 2000; i++) {
            mapper_step(&M, &P, &S, ++now); check_invariants();
            float d = hypotf(M.touch[0].x * P.screen_w - ax, M.touch[0].y * P.screen_h - ay);
            if (d > disp) disp = d;
        }
        assert(disp < 10.5f && disp > 2.0f);    // 仍有活体微颤，但已收敛
        S.keys[0] = 0;
        for (int i = 0; i < 300; i++) { mapper_step(&M, &P, &S, ++now); check_invariants(); }

        // b) 三指同时在場（W + 空格 + 甩鼠标）：轮盘指不被鼠标拉扯（<7px），视角指仍跟手不被护盾掐断
        reset(); M.joy_style = (uint8_t)st; M.joy_tune_custom = true; M.joy_tune = joy_preset_tune((uint8_t)st);
        M.offset_seed = 909090u + (uint32_t)st;
        S.keys[0] = 0x1A; S.keys[1] = 0x2C;
        for (int i = 0; i < 300; i++) { mapper_step(&M, &P, &S, ++now); check_invariants(); }
        assert(downs() == 2);                    // 轮盘 + 空格
        float jx = M.touch[0].x * P.screen_w, jy = M.touch[0].y * P.screen_h, jd = 0;
        float lx0 = M.touch[M.look_slot].x * P.screen_w, look_travel = 0; int three = 0;
        for (int i = 0; i < 600; i++) {
            S.x += (i < 300) ? 16 : -16;
            mapper_step(&M, &P, &S, ++now); check_invariants();
            if (downs() >= 3) three++;
            float d = hypotf(M.touch[0].x * P.screen_w - jx, M.touch[0].y * P.screen_h - jy);
            if (d > jd) jd = d;
            float lt = fabsf(M.touch[M.look_slot].x * P.screen_w - lx0);
            if (lt > look_travel) look_travel = lt;
        }
        assert(three > 100);                     // 确实处于 3 指状态（单指模式到边会换手抬指，3 指并非每帧满）
        assert(jd < 7.0f);                       // 甩鼠标不拉扯轮盘指
        assert(look_travel > 1.0f);              // 视角仍然跟手
        // c) 有其它触点在場时放开方向键：轮盘指 0ms 立即抬起（不留拖尾把系统手势拖出来）
        S.keys[0] = 0; mapper_step(&M, &P, &S, ++now);
        assert(!M.touch[0].down);
        S.keys[1] = 0; S.buttons = 0;
        for (int i = 0; i < 350; i++) { mapper_step(&M, &P, &S, ++now); check_invariants(); }
        for (int q = 0; q < MAPPER_SLOTS; q++) assert(!M.touch[q].down);
    }
    printf("三指护盾：推盘稳态收敛、甩鼠标不拉轮盘指、放方向键即抬、视角仍跟手\n");
}

int main(void)
{
    setbuf(stdout, NULL);
    build();
    test_chain();
    test_repress();
    test_random();
    test_concurrent();
    test_switch();
    test_look_styles();
    test_three_finger_guard();
    test_soak();
    printf("压力与流畅度测试通过\n");
    return 0;
}
