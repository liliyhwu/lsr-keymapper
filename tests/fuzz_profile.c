// 稳定性烟雾测试：用「合法的键位／轨迹檔」当种子做随机变异，喂给真正的解析器，
// 解析通过的再丢进 mapper_step 跑几百帧。ASAN + UBSAN 下不能有任何越界、除零、NaN。
// 随机乱码也一起测（分享码、别人发来的文件都可能长这样）。
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "hand.h"
#include "mapper.h"
#include "profile.h"

static uint32_t seed = 20261216u;
static uint32_t rnd(void) { seed = seed * 1664525u + 1013904223u; return seed >> 8; }

static profile_t P;
static mapper_t M;
static kmlink_state_t S;
static uint32_t now;
static hand_t H;

static size_t make_profile(uint8_t *b)
{
    memset(b, 0, PROFILE_MAX_LEN);
    b[0] = 'K'; b[1] = 'M'; b[2] = (uint8_t)(2 + rnd() % 3); b[3] = (uint8_t)(rnd() % 4); b[4] = (uint8_t)rnd(); b[5] = 6;
    b[6] = (uint8_t)(1 + rnd() % 255); b[7] = (uint8_t)rnd();
    b[8] = (uint8_t)(1 + rnd() % 255); b[9] = (uint8_t)rnd();
    b[10] = 0x1A; b[11] = 0x04; b[12] = 0x16; b[13] = 0x07;
    // 版本 2、3、4 都產生：節點長度依版本而定，只填最後一版（第 4 版）的欄位，舊版多的 byte 會被忽略
    size_t nl = b[2] >= 4 ? PROFILE_NODE_LEN : b[2] == 3 ? PROFILE_NODE_V3 : PROFILE_NODE_V2;
    for (int i = 0; i < 6; i++) {
        uint8_t *o = b + PROFILE_HEADER_LEN + i * nl;
        uint8_t type = (uint8_t)(NODE_HOLD + rnd() % 5);
        o[0] = type; o[1] = (uint8_t)(rnd() % 0xF0);
        for (int k = 2; k < 10; k++) o[k] = (uint8_t)rnd();
        o[10] = (uint8_t)(rnd() % 32); o[11] = (uint8_t)(rnd() % 255);
        o[12] = (uint8_t)rnd(); o[13] = (uint8_t)(rnd() % 3);
        o[14] = (uint8_t)rnd(); o[15] = (uint8_t)(rnd() % 2);
        if (nl >= PROFILE_NODE_V3) {
            o[16] = (uint8_t)rnd();
            o[17] = type == NODE_SWIPE ? (uint8_t)(int8_t)((int)(rnd() % 17) - 8) : 0;
        }
        if (nl >= PROFILE_NODE_LEN) {                       // 第 4 版：B 軌跡與模式
            o[18] = (uint8_t)rnd();
            o[19] = type == NODE_SWIPE ? (uint8_t)(int8_t)((int)(rnd() % 17) - 8) : 0;
            o[20] = type == NODE_SWIPE ? (uint8_t)(rnd() % 4) : 0;
            o[21] = 0;
        }
    }
    return PROFILE_HEADER_LEN + 6 * nl;
}

static size_t make_hand(uint8_t *b)
{
    const int np = 3, nt = 2;
    size_t len = HAND_HEADER + (size_t)(np + nt) * HAND_STROKE_LEN;
    memset(b, 0, HAND_MAX_LEN);
    b[0] = 'H'; b[1] = 'D'; b[2] = 2; b[3] = np + nt;
    b[4] = (uint8_t)rnd(); b[5] = (uint8_t)rnd(); b[6] = (uint8_t)rnd(); b[7] = (uint8_t)rnd();
    b[8] = (uint8_t)(rnd() % 120); b[9] = 0;
    b[10] = (uint8_t)(60 + rnd() % 200); b[11] = 1;
    for (int i = 0; i < np + nt; i++) {
        uint8_t *o = b + HAND_HEADER + i * HAND_STROKE_LEN;
        o[0] = i < np ? HAND_PUSH : HAND_TURN;
        o[1] = (uint8_t)(20 + rnd() % 100); o[2] = (uint8_t)(60 + rnd() % 120);
        for (int k = 3; k < HAND_STROKE_LEN; k++) o[k] = (uint8_t)rnd();
    }
    return len;
}

static void run_mapper(const profile_t *p, const hand_t *h)
{
    mapper_init(&M);
    M.hand = h;
    memset(&S, 0, sizeof S);
    now = 0;
    for (int k = 0; k < 300; k++) {
        for (int j = 0; j < 6; j++) S.keys[j] = (rnd() % 100) < 30 ? (uint8_t)(rnd() % 256) : 0;
        S.mods = (uint8_t)(rnd() % 64);
        S.buttons = (uint8_t)(rnd() % 8);
        S.x = (uint16_t)rnd(); S.y = (uint16_t)rnd(); S.wheel = (uint16_t)(rnd() % 6);
        S.session = (uint8_t)(rnd() % 3); S.flags = (uint8_t)(rnd() % 4);
        mapper_step(&M, p, &S, now += 1 + rnd() % 40);
        for (int t = 0; t < MAPPER_SLOTS; t++) {
            if (!isfinite(M.touch[t].x) || !isfinite(M.touch[t].y) || M.touch[t].x < 0 || M.touch[t].x > 1
                || M.touch[t].y < 0 || M.touch[t].y > 1) {
                printf("触点跑出界：%d = (%.6f, %.6f)\n", t, M.touch[t].x, M.touch[t].y);
                exit(1);
            }
        }
    }
}

int main(int argc, char **argv)
{
    long rounds = argc > 1 ? atol(argv[1]) : 20000;
    uint8_t pb[PROFILE_MAX_LEN], hb[HAND_MAX_LEN], tmp[1600];   // 要比 HAND_MAX_LEN 大，乱码才会覆盖到最长的轨迹档
    size_t pl = make_profile(pb), hl = make_hand(hb);
    long pok = 0, hok = 0, garbage = 0;
    for (long it = 0; it < rounds; it++) {
        if (it & 1) {                                        // 变异合法键位档
            size_t len = pl;
            memcpy(tmp, pb, len);
            int m = 1 + (int)(rnd() % 8);
            for (int i = 0; i < m; i++) {
                switch (rnd() % 4) {
                case 0: if (len) tmp[rnd() % len] ^= (uint8_t)(1u << (rnd() % 8)); break;
                case 1: if (len) tmp[rnd() % len] = (uint8_t)rnd(); break;
                case 2: len = rnd() % (sizeof tmp); break;
                default: if (len && len < sizeof tmp) tmp[len++] = (uint8_t)rnd(); break;
                }
            }
            if (profile_parse(tmp, len, &P)) { pok++; run_mapper(&P, NULL); }
        } else {                                             // 纯乱码
            size_t len = rnd() % (PROFILE_MAX_LEN + 1);
            for (size_t i = 0; i < len; i++) tmp[i] = (uint8_t)rnd();
            if (len > 2 && (it & 2)) { tmp[0] = 'K'; tmp[1] = 'M'; tmp[2] = (uint8_t)(1 + rnd() % 3); }
            if (profile_parse(tmp, len, &P)) pok++;
            garbage++;
        }
        if (it & 1) {                                        // 变异轨迹档，挂到 mapper 一起跑
            size_t len = hl;
            memcpy(tmp, hb, len);
            int m = 1 + (int)(rnd() % 6);
            for (int i = 0; i < m && len; i++) {
                if (rnd() % 2) tmp[rnd() % len] ^= (uint8_t)(1u << (rnd() % 8));
                else tmp[rnd() % len] = (uint8_t)rnd();
            }
            if (hand_parse(tmp, len, &H)) { hok++; run_mapper(&P, &H); }
        } else {
            size_t len = rnd() % 1600;
            for (size_t i = 0; i < len; i++) tmp[i] = (uint8_t)rnd();
            hand_parse(tmp, len, &H);
        }
    }
    printf("稳定性烟雾测试：%ld 轮（乱码 %ld），键位通过 %ld、轨迹通过 %ld，无崩溃、无越界\n", rounds, garbage, pok, hok);
    return 0;
}
