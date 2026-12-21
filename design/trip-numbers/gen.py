"""Mockups for trip-numbers/index.html: numbers of a trip folder, grouped by booking, the ones needed now first.

Run: python3 gen.py. Reuses the phone kit of ../folder-threads/gen.py (fonts and colours of the app).
Every company, town, name and number is invented. Today is Monday 21 December 2026; the trip is Fri 8 to Mon 11 January 2027.
"""
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, '..', 'folder-threads'))
import gen as kit  # noqa: E402

EXTRA = """
.cap{min-height:82px}
.cp{font-family:JBM,monospace;font-size:calc(16px*var(--k));font-weight:700;background:var(--surface2);border:1px solid var(--edge);border-radius:6px;padding:1px 6px;overflow-wrap:anywhere;align-self:flex-start}
.cp.ok{background:var(--greenBg);border-color:var(--green)}
.cp.held{background:color-mix(in srgb,var(--accent) 16%,var(--bg));border-color:var(--accent)}
.grpx{display:flex;flex-direction:column;gap:0;padding:10px 0 4px;border-top:2px solid var(--line)}
.panel>.grpx:first-child{border-top:0;padding-top:2px}
.gh{display:flex;gap:8px;align-items:flex-start}
.gh .c{flex:1;display:flex;flex-direction:column;gap:1px;min-width:0}
.gh b{font-size:calc(17px*var(--k));line-height:1.25}
.gh .dots{color:var(--text3);font-size:calc(18px*var(--k));line-height:1;padding-top:2px}
.nrow{display:flex;gap:10px;align-items:center;min-height:calc(48px*min(var(--k),1.3));padding:4px 0;border-top:1px solid var(--line);flex-wrap:wrap}
.gh+.nrow{border-top:0;margin-top:4px}
.nrow .l{width:6.2em;flex-shrink:0;font-size:calc(14px*var(--k));color:var(--text2)}
.nrow .v{flex:1;min-width:0;display:flex;flex-direction:column;gap:2px}
.nrow .v b{font-size:calc(16px*var(--k))}
.big .nrow{flex-direction:column;align-items:flex-start;gap:2px;padding:6px 0}
.big .nrow .l{width:auto}
.big .nrow .v{width:100%}
.call{border:2px solid var(--edge);border-radius:999px;padding:4px 14px;font-weight:800;font-size:calc(15px*var(--k));min-height:calc(40px*min(var(--k),1.3));display:inline-flex;align-items:center}
.big .call{align-self:stretch;justify-content:center}
.mrow{display:flex;align-items:center;gap:8px;min-height:calc(44px*min(var(--k),1.3));border-top:1px solid var(--line);font-size:calc(15px*var(--k));font-weight:800;color:var(--text)}
.mrow .sm{font-weight:400}
.mrow .chev{margin-left:auto}
.chk{font-size:calc(14px*var(--k));font-weight:800;color:var(--amberText)}
.over{display:flex;align-items:center;gap:8px;min-height:calc(48px*min(var(--k),1.3));font-size:calc(15px*var(--k));color:var(--text2);border-top:2px solid var(--line)}
.over .chev{margin-left:auto}
.oldrow{display:flex;gap:8px;align-items:flex-start;padding:8px 0;border-top:1px solid var(--line)}
.oldrow .c{flex:1;display:flex;flex-direction:column;gap:1px}
.oldrow b{font-size:calc(16px*var(--k))}
.oldrow .x{color:var(--text3);font-size:calc(18px*var(--k))}
.note2{margin:0 12px 10px;background:var(--text);color:var(--bg);border-radius:12px;padding:10px 14px;font-size:calc(15px*var(--k));flex-shrink:0}
.kind{font-size:calc(12px*var(--h));font-weight:800;letter-spacing:.1em;text-transform:uppercase;color:var(--text3)}
.exact{font-family:JBM,monospace;font-size:calc(18px*var(--k));font-weight:700}
.srow{display:flex;flex-direction:column;justify-content:center;min-height:calc(48px*min(var(--k),1.3));border-top:1px solid var(--line);font-size:calc(16px*var(--k));font-weight:700}
.srow.sep{border-top:2px solid var(--line);margin-top:4px}
.day{font-size:calc(18px*var(--k));font-weight:800}
.stop{display:flex;flex-direction:column;gap:2px;padding:6px 0;border-top:1px solid var(--line)}
.panel>.stop:first-child{border-top:0}
.stop .tm{font-size:calc(18px*var(--k));font-weight:800}
.stop b{font-size:calc(16px*var(--k))}
.acts{display:flex;gap:16px;flex-wrap:wrap;font-weight:800;font-size:calc(15px*var(--k));padding-top:4px}
.next{border:2px solid var(--amber);background:var(--amberBg);border-radius:14px;padding:12px 14px;display:flex;flex-direction:column;gap:6px}
.next .st{font-size:calc(12px*var(--h));font-weight:800;letter-spacing:.12em;text-transform:uppercase}
.next b{font-size:calc(20px*var(--k));line-height:1.25}
"""
CSS = kit.CSS + EXTRA
DOTS = '<span class="dots">⋮</span>'


def phone(inner, ios=False, big=False, theme='dark'):
    return kit.phone(inner, ios, big, theme)


TRIP = 'Winter trip to Kornmark'


def cp(v, st=''):
    return f'<span class="cp{" " + st if st else ""}">{v}</span>'


def head(title, line):
    return f'<div class="gh"><span class="c"><b>{title}</b><span class="sm">{line}</span></span>{DOTS}</div>'


def nrow(label, value, kind='copy', st='', sub=''):
    """kind: copy (a chip, tap copies), see (plain bold, nothing to copy), call (number plus Call), check (doubtful)."""
    s = f'<span class="sm">{sub}</span>' if sub else ''
    if kind == 'copy':
        v = cp(value, st)
    elif kind == 'call':
        v = f'<b>{value}</b>'
    elif kind == 'check':
        v = f'<b>{value}</b><span class="chk">Check it</span><span class="sm">It does not agree with its sentence in the mail.</span>'
    else:
        v = f'<b>{value}</b>'
    c = '<span class="call">Call</span>' if kind == 'call' else ''
    return f'<div class="nrow"><span class="l">{label}</span><span class="v">{v}{s}</span>{c}</div>'


def more(n, what, opened=False):
    if opened:
        return '<div class="mrow"><span>Fewer</span><span class="chev">⌃</span></div>'
    return f'<div class="mrow"><span>{n} more <span class="sm">{what}</span></span><span class="chev">⌄</span></div>'


def grp(h, rows, m=''):
    return f'<div class="grpx">{h}{"".join(rows)}{m}</div>'


# ---- The data ----
TRAIN_H = head('Train IC 2417 to Kornmark', 'Fri 8 Jan · from Railco')
CAR_H = head('Rental car, Kestrel Cars', 'Fri 8 to Mon 11 Jan · from Kestrel Cars')
STAY_H = head('Pension Lind', 'Fri 8 to Mon 11 Jan · from Pension Lind')
BACK_H = head('Train RE 3310 to Velmora', 'Mon 11 Jan · from Railco')


def numbers_before(big=False, opened=False, copied=False):
    """21 Dec, before the trip: the booking of each, the rest behind More."""
    st = 'ok' if copied else ''
    train = grp(TRAIN_H, [nrow('Booking', '2308 4471 90')], more(2, 'ticket, seats'))
    if opened:
        car = grp(CAR_H, [nrow('Booking', '1210 5583', st=st), nrow('Driver ID', '1404 2271'),
                          nrow('Branch', '0555 3190 77', 'call')], more(0, '', True))
    else:
        car = grp(CAR_H, [nrow('Booking', '1210 5583', st=st)], more(2, 'driver ID, branch phone'))
    stay = grp(STAY_H, [nrow('Booking', '8063 1142')], more(1, 'phone'))
    back = grp(BACK_H, [nrow('Booking', '2308 5512 07')], more(1, 'seats'))
    other = grp(head('Not tied to a booking', 'From Railco, 5 Dec'), [nrow('Ticket', '9F2K 7TQ', 'check')])
    parts = [train, car, stay, back, other]
    if big:
        parts = [car] if opened else [train, car]
    return f'<p class="sec">Numbers</p><div class="panel" style="gap:0;padding-top:8px">{"".join(parts)}</div>'


def ctx_top(big=False):
    if big:
        return ''
    return '<span class="btn" style="align-self:flex-start">Show the other 2 days</span>'


def page_before(big=False, ios=False, theme='dark', opened=False, copied=False):
    body = ctx_top(big) + numbers_before(big, opened, copied)
    note = ''
    if copied and ios:
        note = '<div class="note2">Copied 1210 5583</div>'
    elif copied:
        note = '<div class="note2" style="background:#2b2b2b;color:#fff">Copied</div>'
    return phone(kit.bar(TRIP) + f'<div class="body">{body}</div>' + note, ios, big, theme)


def numbers_day(big=False):
    """Fri 8 Jan, the travel day: seats and the line to call first on the train, the branch on the car; the stay keeps its booking."""
    train = grp(head('Train IC 2417 to Kornmark', 'Today 07:12 · from Railco'),
                [nrow('Seats', 'Coach 27, seats 64 and 65', 'see', sub='Ada Brenn, Tomas Brenn'),
                 nrow('Booking', '2308 4471 90'),
                 nrow('If delayed', '0555 1100 40', 'call')], more(1, 'ticket'))
    car = grp(head('Rental car, Kestrel Cars', 'Today 12:30 · from Kestrel Cars'),
              [nrow('Booking', '1210 5583'), nrow('Branch', '0555 3190 77', 'call')], more(1, 'driver ID'))
    stay = grp(STAY_H, [nrow('Booking', '8063 1142')], more(1, 'phone'))
    parts = [train] if big else [train, car, stay]
    return f'<p class="sec">Numbers</p><div class="panel" style="gap:0;padding-top:8px">{"".join(parts)}</div>'


def page_day(big=False, ios=False, theme='dark'):
    nxt = ('' if big else '<div class="next"><span class="st">Next: today</span><b>Train IC 2417 to Kornmark, 07:12</b>'
           '<span class="sm" style="color:var(--text)">From Velmora Central, platform 4</span></div>')
    return phone(kit.bar(TRIP) + f'<div class="body">{nxt}{numbers_day(big)}</div>', ios, big, theme)


def page_after(big=False, ios=False, theme='dark'):
    """Sun 10 Jan, during the trip: a booking that is over folds into one row at the end; nothing is lost."""
    body = ('<p class="sec">Numbers</p><div class="panel" style="gap:0;padding-top:8px">'
            + grp(CAR_H, [nrow('Booking', '1210 5583')], more(2, 'driver ID, branch phone'))
            + grp(STAY_H, [nrow('Booking', '8063 1142')], more(1, 'phone'))
            + grp(BACK_H, [nrow('Booking', '2308 5512 07')], more(1, 'seats'))
            + '<div class="over"><span>1 booking that is over</span><span class="chev">⌄</span></div></div>')
    return phone(kit.bar(TRIP) + f'<div class="body">{body}</div>', ios, big, theme)


def hold(big=False, ios=False, theme='dark'):
    dim = f'<div class="dim">{kit.bar(TRIP)}</div>'
    rows = ('<span class="kind">Booking, rental car Kestrel Cars</span><span class="exact">1210 5583</span>'
            '<span class="srow">Copy</span>'
            + ('' if big else '<span class="srow">Search the web</span><span class="srow">Select text</span>')
            + '<span class="srow sep">Open the mail</span><span class="srow">Edit</span>'
            + ('' if big else '<span class="srow">Take it out</span>'))
    inner = (dim + '<div class="sheet"><div class="sh"><span class="t">Booking</span><span class="x">Close</span></div>'
             f'<div class="body" style="gap:2px">{rows}</div></div>')
    return phone(inner, ios, big, theme)


def day_row(big=False, ios=False, theme='dark'):
    """The booking in the days: its booking number as a chip, the rest stays in Numbers."""
    stop = ('<div class="stop"><span class="tm">12:30 <span class="sm">local time</span></span>'
            '<b>Pick up the car at Kestrel Cars, 4 Harbour Road</b>'
            '<span class="sm">Opening hours: Mon to Sat 08:00 to 18:00</span>'
            f'<span class="sm">Booking {cp("1210 5583")}</span>'
            '<span class="sm">From Kestrel Cars\' mail of 3 Dec</span>'
            '<span class="acts"><span>Open the mail</span><span>Directions</span></span></div>')
    train = ('<div class="stop"><span class="tm">07:12 <span class="sm">local time</span></span><b>Train IC 2417 to Kornmark</b>'
             '<span class="txt">From Velmora Central, platform 4</span>'
             f'<span class="sm">Booking {cp("2308 4471 90")}</span><span class="sm">Ada Brenn, seat 64; Tomas Brenn, seat 65</span>'
             '<span class="acts"><span>Ticket</span><span>Map</span></span></div>')
    body = ('<div style="display:flex;justify-content:space-between"><span class="day">Friday 8 January</span>'
            '<span class="lnk" style="font-weight:800;color:var(--accentText)">Add</span></div>'
            f'<div class="panel" style="gap:0">{"" if big else train}{stop}</div>')
    return phone(kit.bar(TRIP) + f'<div class="body">{body}</div>', ios, big, theme)


def today(theme='dark'):
    def r(l, v, call=False):
        return (f'<div class="oldrow"><span class="c"><span class="sm">{l}</span><b>{v}</b>'
                f'<span class="sm" style="color:var(--text3)">{"Tap to call" if call else "Tap to copy"}</span></span><span class="x">⋮</span></div>')
    rows = (r('Phone', '0555 3190 77', True) + r('Booking number', '1210 5583') + r('Driver ID 1404 2271', '1404 2271')
            + r('Car rental company Kestrel Cars', 'Kestrel Cars') + r('Booking number', '2308 4471 90')
            + r('Order number', '27-64 J.') + r('Order number', '2 BC25 5') + r('Booking number', '8063 1142') + r('Account', '295,78 €'))
    body = f'<p class="sec">Numbers and people</p><div class="panel" style="gap:0;padding-top:0">{rows}</div>'
    return phone(kit.bar(TRIP) + f'<div class="body">{body}</div>', False, False, theme)


cap = kit.cap
SUB = 'Caboose design mock, trip numbers. Kornmark, Velmora, Railco, Kestrel Cars, Pension Lind and every number are invented. Today is Mon 21 Dec 2026.'


def page(title, sub, cells):
    return kit.page(title, sub, cells).replace(kit.CSS, CSS)


def render(name, html, n, height=960):
    hp = os.path.join(HERE, name + '.html')
    with open(hp, 'w') as f:
        f.write(html)
    subprocess.run([kit.CHROME, '--no-sandbox', '--headless', '--hide-scrollbars', '--allow-file-access-from-files',
                    f'--screenshot={os.path.join(HERE, name + ".png")}', f'--window-size={kit.width(n)},{height}', 'file://' + hp],
                   check=True, capture_output=True)


def build():
    for t in ('light', 'dark'):
        cells = [
            (cap('0. Today', 'One flat list. No booking named, Tap to copy on every row, a company and an amount as numbers, a coach and seat read as orders.'), today(t)),
            (cap('1. Before the trip, folded', 'A group per booking: what and when, from whom. Its booking number is shown; the rest waits behind More, which names what it holds.'), page_before(theme=t)),
            (cap('2. More opened', 'Driver ID and the branch phone. The chip copies; the phone is a call row. Fewer folds it again.'), page_before(theme=t, opened=True)),
            (cap('3. Copied', 'A tap on the row turns the chip green; Android 13 and later shows its own clipboard note.'), page_before(theme=t, copied=True)),
            (cap('4. On the travel day', 'Seats come first on the train, with the line to call if delayed; the branch phone shows on the car. Known facts, chosen in code.'), page_day(theme=t)),
            (cap('5. Held', 'The tap to copy sheet, then the rows of the folder: Open the mail, Edit, Take it out.'), hold(theme=t)),
        ]
        render(f'android-normal-{t}', page(f'Trip numbers, Android, normal text, {t}', SUB, cells), len(cells))
        cells = [
            (cap('6. In the days', 'The booking row keeps its booking number as a chip. Driver ID and phones live in Numbers.'), day_row(theme=t)),
            (cap('7. During the trip', 'Sun 10 Jan: the train out is over and folds into one last row. Opened, it reads as before.'), page_after(theme=t)),
            (cap('1. iPhone, folded', 'Same groups, rows and words.'), page_before(ios=True, theme=t)),
            (cap('2. iPhone, More opened', 'Same.'), page_before(ios=True, theme=t, opened=True)),
            (cap('3. iPhone, copied', 'The chip turns green; a note over the text box: Copied 1210 5583.'), page_before(ios=True, theme=t, copied=True)),
            (cap('4. iPhone, travel day', 'Same order as Android.'), page_day(ios=True, theme=t)),
        ]
        render(f'iphone-normal-{t}', page(f'Trip numbers, days and iPhone, normal text, {t}', SUB, cells), len(cells))
        cells = [
            (cap('1. Android, folded', 'Label over value; each group still opens on its booking number.'), page_before(big=True, theme=t)),
            (cap('2. Android, More opened', 'Call goes full width under its number.'), page_before(big=True, theme=t, opened=True)),
            (cap('3. Android, travel day', 'Seats first, then booking, then the call row.'), page_day(big=True, theme=t)),
            (cap('4. Android, held', 'Copy first; the folder rows after the rule.'), hold(big=True, theme=t)),
            (cap('5. iPhone, folded', 'Dynamic Type AX5.'), page_before(big=True, ios=True, theme=t)),
            (cap('6. iPhone, travel day', 'Dynamic Type AX5.'), page_day(big=True, ios=True, theme=t)),
        ]
        render(f'large-{t}', page(f'Trip numbers, largest text, {t}', SUB, cells), len(cells))


if __name__ == '__main__':
    build()
