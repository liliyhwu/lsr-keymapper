#include "hand.h"

static uint16_t u16(const uint8_t *p) { return p[0] | p[1] << 8; }

// s[from..to) 的時間中位數（偶數條取中間兩條的平均）。插入排序 O(n²)，n ≤ HAND_MAX(64) 且只在解析時跑一次，夠用
static uint16_t median_ms(const hand_t *h, int from, int to)
{
    uint16_t v[HAND_MAX];
    int n = 0;
    for (int i = from; i < to; i++) {
        uint16_t x = h->s[i].ms;
        int j = n++;
        for (; j > 0 && v[j - 1] > x; j--) v[j] = v[j - 1];
        v[j] = x;
    }
    return n % 2 ? v[n / 2] : (v[n / 2 - 1] + v[n / 2]) / 2;
}

bool hand_parse(const uint8_t *d, size_t len, hand_t *out)
{
    if (len < HAND_HEADER || d[0] != 'H' || d[1] != 'D' || d[2] < 2 || d[2] > 4) return false;
    bool two = d[2] >= 3;
    bool v4 = d[2] == 4;
    size_t head = v4 ? HAND_HEADER_V4 : HAND_HEADER;
    uint8_t n = d[3];
    if (n > HAND_MAX || len != head + (size_t)n * HAND_STROKE_LEN) return false;
    if (v4 && (d[16] > 2 || d[17] > 4)) return false;
    uint16_t dr = u16(d + 8), dms = u16(d + 10);
    uint16_t pms = u16(d + 12), tms = u16(d + 14);
    if (dr > 1000 || (dms && (dms < 40 || dms > 5000))) return false;
    if ((pms && (pms < 30 || pms > 1000)) || (tms && (tms < 20 || tms > 1000))) return false;
    for (int i = 0; i < n; i++) {
        const uint8_t *p = d + head + i * HAND_STROKE_LEN;
        uint8_t key = p[0];                                                          // 版本 3 的 [0] 最高位是 B 套旗標
        if ((key & 0x7f) > HAND_TURN || ((key & 0x80) && !two)) return false;
        if (p[1] < 5 || p[2] < 10) return false;
        if (i) {                                                                    // A 推 → A 轉 → B 推 → B 轉
            const uint8_t *q = d + head + (i - 1) * HAND_STROKE_LEN;
            uint8_t a = two ? (q[0] & 0x80 ? 2 : 0) + (q[0] & 0x7f) : q[0];
            uint8_t b = two ? (key & 0x80 ? 2 : 0) + (key & 0x7f) : key;
            if (b < a) return false;
        }
    }
    out->id = d[4] | d[5] << 8 | d[6] << 16 | (uint32_t)d[7] << 24;
    out->n = n;
    out->n_push = out->n_turn = out->n_push_b = out->n_turn_b = 0;
    out->level = v4 ? d[16] : 1;
    out->bias = v4 ? d[17] : 2;
    out->drift_r = dr / 10000.f;
    out->drift_ms = dms;
    for (int i = 0; i < n; i++) {
        const uint8_t *p = d + head + i * HAND_STROKE_LEN;
        hand_stroke_t *s = &out->s[i];
        s->type = p[0] & 0x7f;
        s->ms = p[1] * 4;
        s->dist = p[2] / 100.f;
        for (int k = 0; k < HAND_POINTS; k++) {
            s->along[k] = p[3 + k] / 200.f;
            s->side[k] = (int8_t)p[3 + HAND_POINTS + k] / 400.f;
        }
        bool b = two && (p[0] & 0x80);
        if (s->type == HAND_PUSH) { if (b) out->n_push_b++; else out->n_push++; }
        else { if (b) out->n_turn_b++; else out->n_turn++; }
    }
    out->push_scale = pms && out->n_push ? pms / (float)median_ms(out, 0, out->n_push) : 1;
    out->turn_scale = tms && out->n_turn ? tms / (float)median_ms(out, out->n_push, out->n) : 1;
    return true;
}
