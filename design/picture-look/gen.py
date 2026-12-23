#!/usr/bin/env python3
"""Make 60 invented pictures for the picture-look measure tool: 15 paper, 15 screen, 15 label and 15 thing.
Only drawn shapes, noise for grain and a small built-in font are used. No real photos and no outside packages."""
import json, os, random, struct, sys, zlib

FONT = {
 ' ': ["00000"]*7, '0': ["01110","10001","10011","10101","11001","10001","01110"],
 '1': ["00100","01100","00100","00100","00100","00100","01110"], '2': ["01110","10001","00001","00010","00100","01000","11111"],
 '3': ["11110","00001","00001","01110","00001","00001","11110"], '4': ["00010","00110","01010","10010","11111","00010","00010"],
 '5': ["11111","10000","11110","00001","00001","10001","01110"], '6': ["00110","01000","10000","11110","10001","10001","01110"],
 '7': ["11111","00001","00010","00100","01000","01000","01000"], '8': ["01110","10001","10001","01110","10001","10001","01110"],
 '9': ["01110","10001","10001","01111","00001","00010","01100"], 'A': ["01110","10001","10001","11111","10001","10001","10001"],
 'B': ["11110","10001","10001","11110","10001","10001","11110"], 'C': ["01110","10001","10000","10000","10000","10001","01110"],
 'D': ["11110","10001","10001","10001","10001","10001","11110"], 'E': ["11111","10000","10000","11110","10000","10000","11111"],
 'F': ["11111","10000","10000","11110","10000","10000","10000"], 'G': ["01110","10001","10000","10111","10001","10001","01110"],
 'H': ["10001","10001","10001","11111","10001","10001","10001"], 'I': ["01110","00100","00100","00100","00100","00100","01110"],
 'J': ["00111","00010","00010","00010","00010","10010","01100"], 'K': ["10001","10010","10100","11000","10100","10010","10001"],
 'L': ["10000","10000","10000","10000","10000","10000","11111"], 'M': ["10001","11011","10101","10101","10001","10001","10001"],
 'N': ["10001","11001","10101","10011","10001","10001","10001"], 'O': ["01110","10001","10001","10001","10001","10001","01110"],
 'P': ["11110","10001","10001","11110","10000","10000","10000"], 'Q': ["01110","10001","10001","10001","10101","10010","01101"],
 'R': ["11110","10001","10001","11110","10100","10010","10001"], 'S': ["01111","10000","10000","01110","00001","00001","11110"],
 'T': ["11111","00100","00100","00100","00100","00100","00100"], 'U': ["10001","10001","10001","10001","10001","10001","01110"],
 'V': ["10001","10001","10001","10001","10001","01010","00100"], 'W': ["10001","10001","10001","10101","10101","10101","01010"],
 'X': ["10001","10001","01010","00100","01010","10001","10001"], 'Y': ["10001","10001","01010","00100","00100","00100","00100"],
 'Z': ["11111","00001","00010","00100","01000","10000","11111"], '.': ["00000","00000","00000","00000","00000","00110","00110"],
 ',': ["00000","00000","00000","00000","00110","00100","01000"], ':': ["00000","00110","00110","00000","00110","00110","00000"],
 '-': ["00000","00000","00000","11111","00000","00000","00000"], '/': ["00001","00010","00010","00100","01000","01000","10000"],
 '%': ["11001","11010","00010","00100","01000","01011","10011"], '#': ["01010","01010","11111","01010","11111","01010","01010"],
 '$': ["00100","01111","10100","01110","00101","11110","00100"], '>': ["10000","01000","00100","00010","00100","01000","10000"],
}

class Pic:
    def __init__(self, w, h, bg):
        self.w, self.h = w, h
        self.px = bytearray(bg * (w * h))
        self.words = []
    def set(self, x, y, c):
        if 0 <= x < self.w and 0 <= y < self.h:
            i = (y * self.w + x) * 3
            self.px[i:i+3] = bytes(c)
    def rect(self, x, y, w, h, c):
        for j in range(max(0, y), min(self.h, y + h)):
            i = (j * self.w + max(0, x)) * 3
            self.px[i:i + 3 * max(0, min(self.w, x + w) - max(0, x))] = bytes(c) * (max(0, min(self.w, x + w) - max(0, x)))
    def circle(self, cx, cy, r, c):
        for y in range(cy - r, cy + r + 1):
            for x in range(cx - r, cx + r + 1):
                if (x - cx) ** 2 + (y - cy) ** 2 <= r * r:
                    self.set(x, y, c)
    def line(self, x0, y0, x1, y1, c, thick=1):
        n = max(abs(x1 - x0), abs(y1 - y0), 1)
        for k in range(n + 1):
            x = round(x0 + (x1 - x0) * k / n); y = round(y0 + (y1 - y0) * k / n)
            for dx in range(thick):
                for dy in range(thick):
                    self.set(x + dx, y + dy, c)
    def text(self, x, y, s, c, scale=2, gap=1):
        if s.strip():
            self.words.append(s.upper())
        for ch in s.upper():
            g = FONT.get(ch, FONT[' '])
            for row, bits in enumerate(g):
                for col, b in enumerate(bits):
                    if b == '1':
                        self.rect(x + col * scale, y + row * scale, scale, scale, c)
            x += (5 + gap) * scale
    def grain(self, rng, amount=8, dark=40):
        for y in range(self.h):
            for x in range(self.w):
                if rng.random() < 0.35:
                    i = (y * self.w + x) * 3
                    d = rng.randint(-amount, amount)
                    for k in range(3):
                        self.px[i + k] = max(0, min(255, self.px[i + k] + d))
        for _ in range(dark):
            x = rng.randrange(self.w); y = rng.randrange(self.h)
            self.line(x, y, x + rng.randint(-30, 30), y + rng.randint(-20, 20), (rng.randint(180, 230),) * 3, 1)
    def save(self, path):
        raw = bytearray()
        for y in range(self.h):
            raw.append(0)
            raw.extend(self.px[y * self.w * 3:(y + 1) * self.w * 3])
        def chunk(t, d):
            return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
        png = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', self.w, self.h, 8, 2, 0, 0, 0))
        png += chunk(b'IDAT', zlib.compress(bytes(raw), 9)) + chunk(b'IEND', b'')
        with open(path, 'wb') as f: f.write(png)

def paper(rng, i):
    p = Pic(480, 360, (rng.randint(95, 140), rng.randint(75, 110), rng.randint(55, 85)))
    p.grain(rng, 6, 20)
    x, y = rng.randint(70, 110), rng.randint(35, 65)
    p.rect(x + 4, y + 5, 310, 250, (40, 35, 30))
    p.rect(x, y, 310, 250, (245, 242, 232))
    ink = (35, 35, 40)
    style = i % 5
    if style == 0:   # letter
        p.text(x + 22, y + 20, "Dear Customer", ink, 2)
        for k in range(7):
            p.rect(x + 22, y + 58 + k * 20, rng.randint(170, 260), 5, ink)
        p.rect(x + 210, y + 200, 70, 24, (180, 30, 30))
    elif style == 1: # receipt
        p.text(x + 70, y + 16, "RECEIPT", ink, 2)
        for k in range(6):
            p.text(x + 20, y + 54 + k * 24, "ITEM %d      %d.%02d" % (k + 1, rng.randint(2, 40), rng.randint(0, 99)), ink, 1)
        p.text(x + 140, y + 214, "TOTAL %d.%02d EUR" % (rng.randint(20, 90), rng.randint(0, 99)), ink, 2)
    elif style == 2: # ticket
        p.rect(x, y + 82, 310, 70, (235, 225, 205))
        p.text(x + 18, y + 28, "TICKET %04d" % rng.randint(1000, 9999), (20, 50, 120), 2)
        p.text(x + 18, y + 96, "18 DEC 10:30  SEAT %d" % rng.randint(1, 44), ink, 2)
        p.text(x + 18, y + 170, "GATE %d" % rng.randint(1, 12), ink, 2)
        for k in range(18):
            p.rect(x + 20 + k * 8, y + 206, 3, 24, ink)
    elif style == 3: # form
        p.text(x + 18, y + 18, "FORM %d" % rng.randint(10, 99), ink, 2)
        for k in range(5):
            p.rect(x + 18, y + 64 + k * 32, 12, 12, (60, 60, 70))
            p.rect(x + 42, y + 66 + k * 32, rng.randint(120, 220), 5, ink)
        p.rect(x + 210, y + 214, 76, 22, (30, 90, 160))
    else:            # bill / invoice
        p.text(x + 18, y + 18, "INVOICE 4471", ink, 2)
        for k in range(5):
            p.rect(x + 18, y + 62 + k * 24, 150, 5, ink); p.rect(x + 220, y + 62 + k * 24, 50, 5, ink)
        p.text(x + 160, y + 200, "DUE 18 DEC", ink, 2)
    return p

def screen(rng, i):
    p = Pic(480, 360, (rng.randint(25, 55), rng.randint(28, 58), rng.randint(35, 70)))
    p.grain(rng, 5, 25)
    x, y = rng.randint(45, 80), rng.randint(25, 60)
    w, h = 320, 250
    p.rect(x - 10, y - 10, w + 20, h + 20, (15, 15, 20))
    p.rect(x, y, w, h, (245, 248, 252))
    if i % 3 == 0:      # chat
        p.rect(x, y, w, 36, (30, 110, 200))
        p.text(x + 14, y + 11, "CHAT", (255, 255, 255), 2)
        for k in range(4):
            bx = x + (80 if k % 2 else 16); bw = rng.randint(120, 190)
            p.rect(bx, y + 52 + k * 42, bw, 28, (210, 230, 250) if k % 2 else (230, 235, 240))
            p.rect(bx + 10, y + 62 + k * 42, bw - 28, 5, (55, 60, 70))
    elif i % 3 == 1:    # booking page
        p.rect(x, y, w, 40, (35, 45, 80))
        p.text(x + 14, y + 12, "BOOKING 4471", (255, 255, 255), 2)
        for k in range(5):
            p.text(x + 16, y + 60 + k * 30, "%02d DEC   %02d:%02d" % (18, 10 + k, k * 7 % 60), (30, 40, 55), 1)
        p.rect(x + 200, y + 190, 90, 26, (30, 140, 70))
    else:               # web page
        p.rect(x, y, w, 28, (230, 235, 240))
        p.rect(x + 12, y + 8, 90, 8, (90, 100, 120))
        for k in range(5):
            p.rect(x + 18, y + 48 + k * 28, rng.randint(180, 280), 6, (45, 50, 65))
        p.rect(x + 18, y + 194, 110, 26, (30, 110, 210))
    return p

def label(rng, i):
    bg = (rng.randint(90, 180), rng.randint(70, 150), rng.randint(55, 120))
    p = Pic(480, 360, bg)
    p.grain(rng, 9, 15)
    x, y = rng.randint(90, 140), rng.randint(70, 120)
    w, h = rng.randint(210, 260), rng.randint(110, 150)
    p.rect(x + 4, y + 4, w, h, (50, 48, 45))
    p.rect(x, y, w, h, (238, 235, 220))
    p.text(x + 14, y + 16, "TYPE %d" % rng.randint(100, 999), (25, 25, 30), 2)
    p.text(x + 14, y + 52, "SN-%05d" % rng.randint(10000, 99999), (15, 15, 20), 3)
    p.text(x + 14, y + 96, "230V 50HZ", (45, 45, 50), 1)
    for k in range(20):
        p.rect(x + 14 + k * 9, y + h - 34, rng.choice([2, 3, 4]), 22, (20, 20, 25))
    return p

def thing(rng, i):
    table = (rng.randint(110, 190), rng.randint(75, 140), rng.randint(45, 95))
    wall = (rng.randint(175, 225), rng.randint(170, 215), rng.randint(155, 205))
    p = Pic(480, 360, wall)
    p.rect(0, 205, 480, 155, table)
    p.grain(rng, 9, 35)
    cx, cy = rng.randint(170, 310), rng.randint(130, 205)
    style = i % 5
    if style == 0:   # cup / mug
        p.rect(cx - 34, cy - 30, 68, 62, (230, 230, 235)); p.circle(cx + 42, cy, 20, (230, 230, 235)); p.circle(cx + 42, cy, 10, table)
        p.rect(cx - 30, cy - 28, 60, 9, (120, 90, 70))
    elif style == 1: # plant pot
        p.rect(cx - 28, cy, 56, 62, (150, 85, 65))
        for a in range(-2, 3):
            p.line(cx, cy, cx + a * 22, cy - rng.randint(50, 80), (35, 120, 60), 3)
        p.circle(cx - 20, cy - 52, 16, (50, 140, 70)); p.circle(cx + 24, cy - 46, 18, (40, 130, 65))
    elif style == 2: # damaged device / laptop
        p.rect(cx - 62, cy - 42, 124, 70, (40, 45, 55)); p.rect(cx - 54, cy - 34, 108, 50, (60, 90, 130))
        p.line(cx - 40, cy - 20, cx + 20, cy + 6, (15, 15, 20), 2); p.line(cx + 10, cy - 28, cx - 10, cy + 8, (20, 20, 25), 2)
        p.rect(cx - 80, cy + 30, 160, 12, (75, 78, 85))
    elif style == 3: # chair
        p.rect(cx - 44, cy - 74, 88, 18, (120, 80, 50)); p.rect(cx - 44, cy - 74, 12, 94, (120, 80, 50)); p.rect(cx + 32, cy - 74, 12, 94, (120, 80, 50))
        p.rect(cx - 48, cy + 8, 96, 16, (130, 85, 52)); p.line(cx - 40, cy + 24, cx - 48, cy + 62, (90, 60, 40), 5); p.line(cx + 40, cy + 24, cx + 48, cy + 62, (90, 60, 40), 5)
        p.line(cx - 18, cy + 28, cx - 30, cy + 46, (70, 45, 30), 3)
    else:            # bottle / jar
        p.rect(cx - 26, cy - 18, 52, 76, (70, 120, 95)); p.rect(cx - 16, cy - 48, 32, 30, (55, 95, 75))
        p.rect(cx - 18, cy - 58, 36, 12, (200, 190, 150)); p.rect(cx - 20, cy + 4, 40, 28, (225, 220, 200))
    return p

def main():
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), 'out')
    os.makedirs(out, exist_ok=True)
    printed = {}
    for kind, fn in (('paper', paper), ('screen', screen), ('label', label), ('thing', thing)):
        for i in range(15):
            name = f'{kind}-{i + 1:02d}.png'
            p = fn(random.Random(f'{kind}-{i}'), i)
            p.save(os.path.join(out, name))
            printed[name] = {'kind': kind, 'lines': p.words}
    with open(os.path.join(out, 'words.json'), 'w', encoding='utf-8') as f:
        json.dump(printed, f, indent=2, sort_keys=True)
        f.write('\n')
    print('made 60 pictures in', out)

if __name__ == '__main__':
    main()
