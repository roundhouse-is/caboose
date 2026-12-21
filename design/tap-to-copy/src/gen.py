"""Mockups for tap-to-copy. Writes HTML sheets into this folder and renders them to PNG one folder up.

Run: python3 gen.py. Every train, town, code and address is invented. Today is Mon 21 Dec 2026.
"""
import os
import subprocess

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.dirname(HERE)
FONTS = os.path.abspath(os.path.join(HERE, '../../../../../site/assets/fonts'))
CHROME = os.path.expanduser('~/.cache/ms-playwright/chromium_headless_shell-1259/chrome-headless-shell-linux64/chrome-headless-shell')

CSS = """
@font-face{font-family:"Archivo";src:url("file://%(f)s/archivo-body.woff2") format("woff2");font-weight:400 900}
@font-face{font-family:"ArchivoD";src:url("file://%(f)s/archivo-display.woff2") format("woff2");font-weight:900}
@font-face{font-family:"JBM";src:url("file://%(f)s/jetbrains-mono.woff2") format("woff2");font-weight:400 700}
[data-theme=dark]{--bg:#141412;--surface:#1c1c19;--surface2:#272723;--line:#36362f;--edge:#7c7c71;--text:#f6f3ea;--text2:#d6d3c4;--text3:#9c9c90;
 --accent:#e23a22;--accentFill:#d6341d;--accentText:#ff6a54;--amber:#f5b21b;--amberText:#f5b21b;--green:#3dbe7f;--greenBg:#1a2c21;--greenText:#3dbe7f;--onAccent:#fffbf2;--sel:#5a2a20}
[data-theme=light]{--bg:#f6f3ea;--surface:#fffbf2;--surface2:#ece8db;--line:#dedacb;--edge:#7f7f73;--text:#141412;--text2:#57574e;--text3:#606056;
 --accent:#e23a22;--accentFill:#d6341d;--accentText:#b82914;--amber:#a66c00;--amberText:#805300;--green:#166e47;--greenBg:#d7e1d4;--greenText:#166e47;--onAccent:#fffbf2;--sel:#f3c9bd}
*{box-sizing:border-box}p,h1,h2,ul{margin:0}
body{margin:0;background:#3f3f39;font-family:Archivo,system-ui,sans-serif;color:#f6f3ea}
.page{padding:20px 24px 26px;display:inline-block}
.ph{border-bottom:2px solid #7c7c71;padding-bottom:8px;margin-bottom:14px}
.ph h1{font-family:ArchivoD,Archivo;font-weight:900;font-size:26px;text-transform:uppercase;line-height:1}
.ph p{font-size:14px;color:#d6d3c4;margin-top:6px;line-height:1.4}
.row{display:flex;gap:22px;align-items:flex-start}
.cap{width:var(--w);min-height:80px;font-size:13px;color:#d6d3c4;margin-bottom:8px;line-height:1.35}
.cap b{color:#fffbf2;display:block;font-size:14px}
.phone{--k:1;--h:1;width:var(--w);height:var(--ht);background:var(--bg);color:var(--text);border-radius:26px;overflow:hidden;display:flex;flex-direction:column;border:3px solid #0c0c0a;position:relative}
.phone.ios{border-radius:46px}
.big{--k:1.9;--h:1.3}
.sb{height:30px;display:flex;justify-content:space-between;align-items:center;padding:0 22px;font-size:13px;font-weight:700;flex-shrink:0}
.ios .sb{height:48px;padding:0 34px}
.island{width:110px;height:30px;border-radius:20px;background:#0c0c0a}
.bar{display:flex;align-items:center;gap:10px;padding:6px 12px 10px;border-bottom:2px solid var(--text);flex-shrink:0;min-height:52px}
.ios .bar{border-bottom:0}
.bar .t{font-weight:800;font-size:calc(16px*min(var(--k),1.3));flex:1;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.ic{width:calc(24px*min(var(--k),1.5));height:calc(24px*min(var(--k),1.5));flex-shrink:0;stroke:var(--text);fill:none;stroke-width:2;stroke-linecap:square}
.body{flex:1;overflow:hidden;padding:12px 16px;display:flex;flex-direction:column;gap:calc(10px*var(--h))}
.body>*{flex-shrink:0}
.me{align-self:flex-end;max-width:85%;background:var(--surface2);border-radius:14px 14px 4px 14px;padding:10px 12px;font-size:calc(16px*var(--k));line-height:1.4}
.big .me{max-width:100%}
.ans{font-size:calc(16px*var(--k));line-height:1.5;display:flex;flex-direction:column;gap:calc(6px*var(--h))}
.ans ul{list-style:none;padding:0;display:flex;flex-direction:column;gap:calc(6px*var(--h))}
.ans li{display:flex;gap:0}
.ans li>i{font-style:normal;color:var(--text3);width:calc(22px*var(--k));flex-shrink:0}
.ans li>span{flex:1;min-width:0}
.toast{position:absolute;left:50%;transform:translateX(-50%);bottom:calc(84px*min(var(--k),1.3));background:var(--text);color:var(--bg);font-weight:700;font-size:calc(15px*min(var(--k),1.7));padding:8px 16px;border-radius:999px;white-space:nowrap;display:flex;gap:8px;align-items:center;max-width:90%}
.toast span{overflow:hidden;text-overflow:ellipsis}
.toast svg{width:1em;height:1em;stroke:var(--bg);fill:none;stroke-width:3}
.toast b{font-family:JBM,monospace}
/* the chip: an exact string that a tap copies. Chosen by the owner */
.k{font-family:JBM,monospace;font-size:.9em;background:var(--surface2);border:1px solid var(--edge);border-radius:6px;padding:0 .3em;-webkit-box-decoration-break:clone;box-decoration-break:clone}
.k.ok{background:var(--greenBg);border-color:var(--green)}
.k.held{background:var(--sel);border-color:var(--text)}
.v2 .k,.v3 .k{background:none;border:0;padding:0;border-radius:0;text-decoration-line:underline;text-decoration-style:dotted;text-decoration-color:var(--text3);text-decoration-thickness:max(2px,.12em);text-underline-offset:.24em;text-decoration-skip-ink:none}
.v2 .k{font-family:inherit;font-size:1em}
/* today: inline code is mono on a faint ground, nothing more */
.c0{font-family:JBM,monospace;font-size:.88em;background:color-mix(in srgb,#888880 14%,transparent);padding:0 .15em}
.tw{position:relative;display:inline}
.tip{position:absolute;bottom:calc(100% + 6px);left:50%;transform:translateX(-50%);background:var(--text);color:var(--bg);font-family:Archivo;font-weight:800;font-size:calc(14px*min(var(--k),1.6));padding:5px 12px;border-radius:999px;white-space:nowrap;display:flex;gap:6px;align-items:center;line-height:1.2}
.tip svg{width:1em;height:1em;stroke:var(--bg);fill:none;stroke-width:3}
.selw{background:var(--sel);position:relative}
.hdl{position:absolute;bottom:-14px;width:14px;height:14px;background:var(--accent);border-radius:0 50% 50% 50%}
.hdl.l{left:-14px;border-radius:50% 0 50% 50%}.hdl.r{right:-14px}
.fbar{position:absolute;display:flex;background:var(--surface);border:2px solid var(--edge);border-radius:12px;font-weight:700;font-size:15px;white-space:nowrap}
.fbar span{padding:10px 12px}
.foot{flex-shrink:0;border-top:2px solid var(--line);padding:10px 12px 14px;display:flex;gap:10px;align-items:center;background:var(--bg)}
.box{flex:1;min-height:calc(48px*min(var(--k),1.5));border:2px solid var(--edge);border-radius:999px;display:flex;align-items:center;padding:4px 16px;font-size:calc(16px*var(--k));color:var(--text3)}
.round{width:calc(48px*min(var(--k),1.4));height:calc(48px*min(var(--k),1.4));border-radius:50%;border:2px solid var(--edge);display:flex;align-items:center;justify-content:center;flex-shrink:0}
.round.p{background:var(--accentFill);border-color:var(--accentFill)}
.round.p .ic{stroke:var(--onAccent)}
.scrim{position:absolute;inset:0;background:rgba(12,12,10,.55)}
.sheet{position:absolute;left:0;right:0;bottom:0;background:var(--surface);border-top:2px solid var(--edge);border-radius:20px 20px 0 0;padding:8px 0 18px;display:flex;flex-direction:column}
.ios .sheet{bottom:8px;left:8px;right:8px;border:2px solid var(--edge);border-radius:30px;padding-bottom:12px}
.grab{width:40px;height:5px;border-radius:3px;background:var(--edge);align-self:center;margin-bottom:10px}
.sh{padding:4px 20px 12px;border-bottom:1px solid var(--line);display:flex;flex-direction:column;gap:2px}
.sh .v{font-family:JBM,monospace;font-weight:700;font-size:calc(20px*min(var(--k),1.7));line-height:1.3;overflow-wrap:anywhere}
.sh .kind{font-size:calc(14px*var(--k));color:var(--text2)}
.mi{display:flex;align-items:center;gap:14px;min-height:calc(52px*min(var(--k),1.4));padding:6px 20px;font-size:calc(17px*var(--k));font-weight:600;border-bottom:1px solid var(--line)}
.mi:last-child{border-bottom:0}
.mi .ic{width:calc(22px*min(var(--k),1.5));height:calc(22px*min(var(--k),1.5))}
.sysclip{position:absolute;left:14px;bottom:86px;background:#2b2b27;color:#f6f3ea;border-radius:16px;padding:10px 14px;font-size:13px;width:150px;border:1px solid #55554c}
.sysclip b{display:block;font-family:JBM,monospace;font-size:14px;margin-top:2px}
.sysclip .s{color:#c9c6b8;font-size:11px}
.live{background:#141412;color:#f6f3ea}
.livebody{flex:1;display:flex;flex-direction:column;align-items:center;justify-content:center;padding:20px;gap:16px;text-align:center}
.cap2{font-family:ArchivoD,Archivo;font-weight:900;text-transform:uppercase;font-size:calc(26px*min(var(--k),1.3));line-height:1.02}
.heard{color:#9c9c90;font-size:14px}
.arch{width:120px;height:120px;border-radius:999px 999px 6px 6px;border:3px solid #e23a22;margin-bottom:10px}
.lbtns{display:flex;gap:16px;justify-content:center;padding:0 0 28px}
.lbtns span{border:2px solid #7c7c71;border-radius:999px;padding:12px 26px;font-weight:800}
.dim{color:var(--text3)}
.ul{text-decoration:underline;text-decoration-color:var(--accentText);text-underline-offset:3px;color:var(--accentText)}
""".replace("%(f)s", FONTS)

ICON = {
    'back': '<svg class="ic" viewBox="0 0 24 24"><path d="M19 12H5M11 6l-6 6 6 6"/></svg>',
    'more': '<svg class="ic" viewBox="0 0 24 24"><circle cx="12" cy="5" r="1"/><circle cx="12" cy="12" r="1"/><circle cx="12" cy="19" r="1"/></svg>',
    'mic': '<svg class="ic" viewBox="0 0 24 24"><rect x="9" y="3" width="6" height="11" rx="3"/><path d="M5 11a7 7 0 0 0 14 0M12 18v3"/></svg>',
    'plus': '<svg class="ic" viewBox="0 0 24 24"><path d="M12 5v14M5 12h14"/></svg>',
    'copy': '<svg class="ic" viewBox="0 0 24 24"><rect x="8" y="8" width="12" height="12" rx="2"/><path d="M16 8V4H4v12h4"/></svg>',
    'search': '<svg class="ic" viewBox="0 0 24 24"><circle cx="10" cy="10" r="6"/><path d="M15 15l6 6"/></svg>',
    'ask': '<svg class="ic" viewBox="0 0 24 24"><path d="M4 5h16v11H9l-5 4z"/></svg>',
    'select': '<svg class="ic" viewBox="0 0 24 24"><path d="M5 4v16M19 4v16M9 12h6"/></svg>',
    'map': '<svg class="ic" viewBox="0 0 24 24"><path d="M12 21s-7-6.5-7-12a7 7 0 0 1 14 0c0 5.5-7 12-7 12z"/><circle cx="12" cy="9" r="2.5"/></svg>',
    'tick': '<svg viewBox="0 0 24 24"><path d="M4 12l5 5L20 6"/></svg>',
}

TITLE = 'Train to Kessling'
ASK = 'Which train do I take tomorrow, and where do I go?'


def sb(ios, dark_live=False):
    if ios:
        return '<div class="sb"><span>10:03</span><span class="island"></span><span>■■</span></div>'
    return '<div class="sb"><span>10:00</span><span>▮▮▮</span></div>'


def bar(title=TITLE):
    return f'<div class="bar">{ICON["back"]}<span class="t">{title}</span>{ICON["more"]}</div>'


def foot():
    return (f'<div class="foot"><span class="round">{ICON["plus"]}</span>'
            f'<span class="box">Message</span><span class="round p">{ICON["mic"]}</span></div>')


def phone(inner, ios=False, big=False, theme='dark', extra=''):
    cls = 'phone' + (' ios' if ios else '') + (' big' if big else '')
    return f'<div class="{cls}" data-theme="{theme}">{sb(ios)}{inner}{extra}</div>'


def k(t, state=''):
    return f'<span class="k {state}">{t}</span>'


def toast(t):
    return f'<div class="toast">{ICON["tick"]}<span>Copied <b>{t}</b></span></div>'


def tipped(t):
    return f'<span class="tw">{k(t, "ok")}<span class="tip">{ICON["tick"]}Copied</span></span>'


def ul(items):
    return '<ul>' + ''.join(f'<li><i>•</i><span>{x}</span></li>' for x in items) + '</ul>'


def after_items(copied=False, held=None):
    train = tipped('IC 2417') if copied == 'tip' else k('IC 2417', 'ok' if copied else ('held' if held == 'train' else ''))
    addr = k('Pier Street 12, Kessling', 'held' if held == 'addr' else '')
    return [
        f'Train {train}, leaves <b>08:42</b> from <b>platform 5</b> at Velmora Central',
        'Arrives <b>11:15</b> at Kessling Harbour, platform 2',
        'Ticket desk: counters 14 to 18, upstairs',
        'Bikes and big bags: car 9',
        f'Booking {k("KX7-QM4P")}',
        f'It comes in as {k("RE 3310")} from Orlen. If that one runs late, so does yours.',
        f'Harbour exit: {addr}',
    ]


def chat_after(copied=False, held=None, big=False):
    return (bar() + '<div class="body">'
            f'<p class="me">{ASK}</p>'
            '<div class="ans"><p>Your trip on Fri 8 Jan:</p>'
            + ul(after_items(copied, held)) + '</div></div>' + foot())


def answer_only(v, ios, big, th):
    inner = (bar() + '<div class="body"><div class="ans"><p>Your trip on Fri 8 Jan:</p>' + ul(after_items()) + '</div></div>')
    ht = 700 if big else 470
    cls = 'phone' + (' ios' if ios else '') + (' big' if big else '')
    return f'<div class="{v}"><div class="{cls}" data-theme="{th}" style="height:{ht}px">{sb(ios)}{inner}</div></div>'


VARIANTS = [('v1', '1. Chip', 'Mono in a box with an outline. Chosen by the owner.'),
            ('v2', '2. Dotted underline', 'Body text, a dotted line in text3 under it.'),
            ('v3', '3. Mono, dotted underline', 'Mono text, the same dotted line, no box.')]


def variants_page(th):
    rows = ''
    for v, t, d in VARIANTS:
        cells = ''.join(f'<div><div class="cap" style="min-height:0"><b>{t}</b>{c}</div>{answer_only(v, ios, big, th)}</div>'
                        for c, ios, big in [('Android, normal', False, False), ('iPhone, normal', True, False), ('Android, largest', False, True), ('iPhone AX5', True, True)])
        rows += f'<p class="cap" style="width:auto;min-height:0;margin:18px 0 8px;font-size:15px">{d}</p><div class="row">{cells}</div>'
    return (f'<!doctype html><html><head><meta charset="utf-8"><style>{CSS}</style></head>'
            f'<body><div class="page" style="--w:360px"><div class="ph"><h1>Three ways to mark a copyable bit, {th}</h1><p>{SUB}</p></div>{rows}</div></body></html>')


def chat_before_android():
    sel = '<span class="selw">2417<span class="hdl l"></span><span class="hdl r"></span></span>'
    items = [
        f'<b>Train:</b> IC {sel}',
        '<b>Departs:</b> 08:42, platform 5, Velmora Central',
        '<b>Arrives:</b> 11:15, platform 2, Kessling Harbour',
        '<b>Ticket desk:</b> counters 14 to 18',
        '<b>Bikes and big bags:</b> car 9',
        '<b>Booking:</b> KX7-QM4P',
        '<b>Comes in as:</b> RE 3310 from Orlen',
        '<b>Harbour exit:</b> Pier Street 12, Kessling',
    ]
    fb = '<div class="fbar" style="top:146px;left:40px"><span>Copy</span><span>Ask about this</span><span>Select all</span></div>'
    return (bar() + '<div class="body">'
            f'<p class="me">{ASK}</p>'
            '<div class="ans"><p>Here are the details for your trip on Fri 8 Jan:</p>' + ul(items) + '</div></div>' + foot()), fb


def chat_before_ios():
    words = ('Here are the details for your trip on Fri 8 Jan:<br><br>• Train: IC <span class="selw">2417</span><br>• Departs: 08:42, platform 5, Velmora Central<br>'
             '• Arrives: 11:15, platform 2, Kessling Harbour<br>• Ticket desk: counters 14 to 18<br>• Bikes and big bags: car 9<br>• Booking: KX7-QM4P<br>'
             '• Comes in as: RE 3310 from Orlen<br>• Harbour exit: Pier Street 12, Kessling')
    return ('<div class="bar"><span class="t" style="text-align:center">Pick the words</span></div>'
            '<div class="bar" style="position:absolute;top:48px;left:0;right:0;border:0;pointer-events:none"><svg class="ic" viewBox="0 0 24 24"><path d="M6 6l12 12M18 6L6 18"/></svg></div>'
            f'<div class="body"><p style="font-size:calc(16px*var(--k));line-height:1.5">{words}</p></div>'
            '<div class="foot" style="border-top:2px solid var(--line)"><span class="round p" style="flex:1;border-radius:999px;height:48px;color:var(--onAccent);font-weight:800">Ask about this</span></div>')


def sheet(value, rows, kind='', ios=False):
    icons = {'Copy': 'copy', 'Search the web': 'search', 'Ask about this': 'ask', 'Select text': 'select', 'Open in Maps': 'map'}
    kd = f'<span class="kind">{kind}</span>' if kind else ''
    items = ''.join(f'<div class="mi">{ICON[icons[r]]}<span>{r}</span></div>' for r in rows)
    return f'<div class="scrim"></div><div class="sheet"><span class="grab"></span><div class="sh"><span class="v">{value}</span>{kd}</div>{items}</div>'


ROWS = ['Copy', 'Search the web', 'Ask about this', 'Select text']
AROWS = ['Copy', 'Open in Maps', 'Search the web', 'Ask about this', 'Select text']


def live(big=False):
    return ('<div class="livebody"><div class="arch"></div>'
            '<p class="cap2">Your train is IC 2417. It leaves at 08:42 from platform 5.</p>'
            '<p class="heard">“Which train do I take tomorrow?”</p></div>'
            '<div class="lbtns"><span>Mute</span><span>End</span></div>')


def page(title, sub, cells, w=360, ht=780):
    out = ''.join(f'<div><div class="cap">{c}</div>{p}</div>' for c, p in cells)
    return (f'<!doctype html><html><head><meta charset="utf-8"><style>{CSS}</style></head>'
            f'<body><div class="page" style="--w:{w}px;--ht:{ht}px"><div class="ph"><h1>{title}</h1><p>{sub}</p></div>'
            f'<div class="row">{out}</div></div></body></html>')


def cap(t, d):
    return f'<b>{t}</b>{d}'


SUB = 'Caboose design mock, draft. Tap to copy. Invented train, towns, codes and address; today is Mon 21 Dec 2026.'


def build():
    shots = {}
    for th in ('light', 'dark'):
        b_and, fb = chat_before_android()
        shots[f'before-after-{th}'] = page(f'Before and after, normal text, {th}', SUB, [
            (cap('1. Android today', 'The model writes labels in bold. Holding selects one word: "2417", not "IC 2417". Dragging the handles is the only way to get the whole number.'), phone(b_and, theme=th, extra=fb)),
            (cap('2. Android after', 'Exact strings to copy sit in chips: train, booking, inbound train, address. What to look for on the signs is bold. Labels are gone.'), phone(chat_after(), theme=th)),
            (cap('3. iPhone today', 'Holding a part opens Pick the words, the whole answer in a sheet, where the handles of iOS pick what to copy.'), phone(chat_before_ios(), ios=True, theme=th)),
            (cap('4. iPhone after', 'The same chips and words as Android.'), phone(chat_after(), ios=True, theme=th)),
        ])
        shots[f'copy-menu-{th}'] = page(f'Tap copies, hold opens the menu, normal text, {th}', SUB, [
            (cap('5. Android, a tap on IC 2417', 'The chip turns green for 1.5 s and the phone ticks. Android 13 and later show their own clipboard note, so the app adds no word of its own. TalkBack hears "Copied IC 2417".'), phone(chat_after(copied=True), theme=th, extra='<div class="sysclip"><span class="s">System, Android 13+</span><b>IC 2417</b></div>')),
            (cap('6. iPhone, a tap on IC 2417', 'The chip turns green, and iOS says nothing by itself, so a small note stands above the text box for 1.5 s, where Android puts its own. VoiceOver hears "Copied IC 2417".'), phone(chat_after(copied=True), ios=True, theme=th, extra=toast('IC 2417'))),
            (cap('7. Android, holding IC 2417', 'A small sheet: the exact text, then what can be done with it. Search the web only when a search is set up. Select text goes back to picking words.'), phone(chat_after(held='train'), theme=th, extra=sheet('IC 2417', ROWS))),
            (cap('8. iPhone, holding IC 2417', 'A sheet of our own, as high as its rows, as on the rest of the iPhone app.'), phone(chat_after(held='train'), ios=True, theme=th, extra=sheet('IC 2417', ROWS, ios=True))),
        ])
        shots[f'largest-{th}'] = page(f'Largest text, {th}', SUB, [
            (cap('9. Android, largest', 'Answers start at the edge; chips grow with the words and wrap like words, each line piece boxed.'), phone(chat_after(), big=True, theme=th)),
            (cap('10. iPhone AX5, a tap', 'The note grows with the text and stays on one line; a long value is cut there, the chip keeps all of it.'), phone(chat_after(copied=True), ios=True, big=True, theme=th, extra=toast('IC 2417'))),
            (cap('11. Android, holding, largest', 'Rows grow, the text on top wraps. Every row is still on screen.'), phone(chat_after(held='train'), big=True, theme=th, extra=sheet('IC 2417', ROWS))),
            (cap('12. iPhone AX5, holding an address', 'The address wraps in the head of the sheet. Open in Maps is there because the phone knows it is an address and has a maps app.'), phone(chat_after(held='addr'), ios=True, big=True, theme=th, extra=sheet('Pier Street 12, Kessling', AROWS, 'Address', ios=True))),
        ])
        shots[f'kinds-live-{th}'] = page(f'Other kinds and Live, {th}', SUB, [
            (cap('13. Android, holding an address', 'The phone itself names it an address, so Open in Maps joins the rows.'), phone(chat_after(held='addr'), theme=th, extra=sheet('Pier Street 12, Kessling', AROWS, 'Address'))),
            (cap('14. iPhone, holding an address', 'The same rows in the same order.'), phone(chat_after(held='addr'), ios=True, theme=th, extra=sheet('Pier Street 12, Kessling', AROWS, 'Address', ios=True))),
            (cap('15. Android Live', 'Live is spoken: the caption shows plain words, no chips. The voice reads the number as a person says it.'), f'<div class="phone live" data-theme="dark">{sb(False)}{live()}</div>'),
            (cap('16. Android chat after Live', 'The same turn in the chat has its chips, to tap once Live is over.'), phone(chat_after(), theme=th)),
        ])
        shots[f'alternatives-{th}'] = page(f'Alternatives, {th}', 'Caboose design mock, draft. Not recommended. Invented data.', [
            (cap('A. The phone finds them itself', 'Platform detectors mark a time and an address, never the train, the booking or the inbound train. Android and iPhone find different things.'), phone(bar() + '<div class="body">' + f'<p class="me">{ASK}</p><div class="ans"><p>Here are the details for your trip on <span class="ul">Fri 8 Jan</span>:</p>' + ul([
                '<b>Train:</b> IC 2417', '<b>Departs:</b> <span class="ul">08:42</span>, platform 5, Velmora Central', '<b>Arrives:</b> <span class="ul">11:15</span>, platform 2, Kessling Harbour',
                '<b>Ticket desk:</b> counters 14 to 18', '<b>Booking:</b> KX7-QM4P', '<b>Comes in as:</b> RE 3310 from Orlen', '<b>Harbour exit:</b> <span class="ul">Pier Street 12, Kessling</span>']) + '</div></div>' + foot(), theme=th)),
            (cap('B. Everything is a chip', 'What the tester asked for word by word: every id and important bit. Twelve chips in seven lines; the eye finds nothing first, and a scroll copies by mistake.'), phone(bar() + '<div class="body">' + f'<p class="me">{ASK}</p><div class="ans"><p>Your trip on {k("Fri 8 Jan")}:</p>' + ul([
                f'Train {k("IC 2417")}, leaves {k("08:42")} from {k("platform 5")}', f'Arrives {k("11:15")}, {k("platform 2")}', f'Ticket desk: counters {k("14")} to {k("18")}',
                f'Bikes and big bags: car {k("9")}', f'Booking {k("KX7-QM4P")}', f'Comes in as {k("RE 3310")} from Orlen', f'Harbour exit: {k("Pier Street 12, Kessling")}']) + '</div></div>' + foot(), theme=th)),
        ])
    for th in ('light', 'dark'):
        hp = os.path.join(HERE, f'variants-{th}.html')
        with open(hp, 'w') as f:
            f.write(variants_page(th))
        subprocess.run([CHROME, '--no-sandbox', '--headless', '--hide-scrollbars', '--allow-file-access-from-files',
                        f'--screenshot={os.path.join(OUT, f"variants-{th}.png")}', '--window-size=1554,2780',
                        'file://' + hp], check=True, capture_output=True)
        png = os.path.join(OUT, f'variants-{th}.png')
        subprocess.run(['magick', png, '-trim', '+repage', '-bordercolor', '#3f3f39', '-border', '22', png], check=True)
    for name, html in shots.items():
        hp = os.path.join(HERE, name + '.html')
        with open(hp, 'w') as f:
            f.write(html)
        n = 2 if name.startswith('alternatives') else 4
        width = 48 + n * 360 + (n - 1) * 22
        subprocess.run([CHROME, '--no-sandbox', '--headless', '--hide-scrollbars', '--allow-file-access-from-files',
                        f'--screenshot={os.path.join(OUT, name + ".png")}', f'--window-size={width},{1000}',
                        'file://' + hp], check=True, capture_output=True)


if __name__ == '__main__':
    build()
