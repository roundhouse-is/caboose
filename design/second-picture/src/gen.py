#!/usr/bin/env python3
"""Makes index.html: changing a picture with a second one. Invented pictures only."""
import base64, os, sys
H = os.path.dirname(os.path.abspath(__file__)); F = os.path.join(H, '../../../../site/assets/fonts')
rd = lambda n: open(os.path.join(H, n), encoding='utf-8').read()
b64 = lambda p: base64.b64encode(open(p, 'rb').read()).decode()
fonts = ''.join(f'@font-face{{font-family:{n};src:url(data:font/woff2;base64,{b64(os.path.join(F, f))}) format("woff2");font-weight:{w}}}' for n, f, w in
  (('Archivo', 'archivo-body.woff2', '400 900'), ('ArchivoD', 'archivo-display.woff2', '900')))
S = lambda p, c='': f'<svg class="ic {c}" viewBox="0 0 24 24" aria-hidden="true">{p}</svg>'
CH, BK, LR = S('<path d="M9 5l7 7-7 7"/>'), S('<path d="M15 5l-7 7 7 7"/>'), S('<path d="M9 6l-6 6 6 6M15 6l6 6-6 6"/>')
DOTS = S('<circle cx="4" cy="12" r="2"/><circle cx="12" cy="12" r="2"/><circle cx="20" cy="12" r="2"/>', 'fill')
GEAR = S('<circle cx="12" cy="12" r="3"/><path d="M10.3 3h3.4l.5 2.6 1.9 1.1 2.5-.9 1.7 3-2 1.7v2.2l2 1.7-1.7 3-2.5-.9-1.9 1.1-.5 2.6h-3.4l-.5-2.6-1.9-1.1-2.5.9-1.7-3 2-1.7v-2.2l-2-1.7 1.7-3 2.5.9 1.9-1.1z"/>')
PEN = S('<path d="M4 20l1-5L16 4l4 4L9 19z"/>')
def phone(ios, inner, fix=0):
    out = ''
    for t in ('lt', 'dk'):
        for b in (0, 1):
            bar = f'<div class="sb"><span>09:39</span><i class="bat"></i></div>'
            x = inner(b) if callable(inner) else inner
            out += f'<div class="v {t}{b}"><div class="p {"ios" if ios else "and"} {t} {"lg" if b else ""} {"fix" if fix else ""}">{bar}{x}</div></div>'
    return out
def fig(cap, sub, ios, inner, fix=0): return f'<figure><figcaption>{cap}<span>{sub}</span></figcaption>{phone(ios, inner, fix)}</figure>'
nav = lambda: f'<div class="nav"><i class="cir">{BK}</i><span class="pil">Add {DOTS}</span></div>'
ttl = lambda t: f'<div class="ttl">{t}</div>'
box = '<div class="bx">Message</div>'
st = lambda t: f'<div class="st">{t}</div>'
cd = lambda *r: f'<div class="cd">{"".join(r)}</div>'
row = lambda a, s='', e=CH: f'<div class="rw"><span><b>{a}</b>{f"<span class=sm>{s}</span>" if s else ""}</span>{e}</div>'
tm = lambda t, a, s: f'<div class="rw tm2"><b>{t}</b><span><b>{a}</b><span class="sm">{s}</span></span>{CH}</div>'
q = lambda a, s: f'<div class="rw q"><i class="dot no"></i><span><b>{a}</b><span class="sm">{s}</span></span>{CH}</div>'
Q, A = 'Gate and bag drop', 'Bag drop: hall B, desks 14 to 18, from 19:10 to 20:55. Gate 22, may still change.'

X_ = S('<path d="M6 6l12 12M18 6L6 18"/>'); UP = S('<path d="M12 20V5M5 12l7-7 7 7"/>'); PL = S('<path d="M12 5v14M5 12h14"/>')
im = lambda n, c='': f'<div class="im {n} {c}"></div>'
W = 'Put this face on the woman at the left'
head = lambda ios: (f'<div class="nav"><i class="cir">{BK}</i><b style="text-align:center">Two people on a bench</b><i class="cir">{DOTS}</i></div>' if ios else f'<div class="nav"><i class="cir">{BK}</i><b>Two people on a bench</b><i class="cir">{DOTS}</i></div>')
inp = f'<div class="in">{PL}<span>{W}</span><i class="snd">{UP}</i></div>'
def pcs(*l): return '<div class="pcs">' + ''.join(f'<div class="pc {"on" if on else ""}">{im(n)}{f"<b>{t}</b>" if on else f"<span class=r>{t}</span>"}<i class="x">{X_}</i></div>' for n, t, on in l) + '</div>'
mode = lambda ios: '' if ios else f'<div class="mod"><span>Makes a picture of your words</span>{X_}</div>'
def comp(ios, inner): return (f'<span class="chm">{X_}Make a picture</span>' if ios else '') + f'<div class="cmp">{inner}{inp}</div>'
def scr(ios, inner, thr=None): return lambda b: head(ios) + '<div class="thr">' + (thr or im('bench') + '<div class="cap">Two people on a park bench</div>') + '</div>' + (comp(ios, inner) if inner else f'<div class="bx">Message</div>')
HINT = '<div class="hint">Tap a picture to change that one.</div>'
new = lambda ios: mode(ios) + pcs(('bench', 'Is changed', 1), ('face', 'Is used', 0)) + HINT
old = lambda ios: f'<div class="hint">Your photo is changed as you ask.</div>{mode(ios)}<div class="old">{im("face")}{X_}</div>'
def slide(ios): return (f'<figure><figcaption>{"iPhone" if ios else "Android"}</figcaption><div class="ba one" style="--x:94%"><div class="aft">{phone(ios, scr(ios, new(ios)), 1)}</div><div class="bef" aria-hidden="true">{phone(ios, scr(ios, old(ios)), 1)}</div><b class="lb">Today</b><b class="la">Then</b><div class="ln"></div>'
      f'<button type="button" class="hd" role="slider" aria-label="Attaching a photo: today and then" aria-valuemin="0" aria-valuemax="100" aria-valuenow="94">{LR}</button></div></figure>')
SL = slide(0) + slide(1)
swap = pcs(('bench', 'Is used', 0), ('face', 'Is changed', 1)) + HINT
oneonly = mode(0) + pcs(('bench', 'Is changed', 1), ('face', 'Not used', 0)) + '<div class="hint">This model works with one picture. Tap the one to change.</div>'
done = im('face', 'mine') + f'<span class="me">{W}</span>' + im('both') + '<span class="lnk2">Edited from the earlier image, with your photo</span><div class="cap">image-edit</div>'
flt = im('face', 'mine') + f'<span class="me">{W}</span><div class="flt"><b>The picture was not changed</b><span>This model takes only one picture. Both of yours are kept.</span><span class="bt">Change it without the photo</span></div>'
STATES = (fig('After a tap on the face', 'Now the photo is changed, and the made picture is used for it.', 1, scr(1, swap), 1) + fig('A model that takes one picture', 'Known before you send.', 0, scr(0, oneonly), 1)
  + fig('The result', 'The line names both. A tap on it leads to the earlier picture.', 1, scr(1, '', done), 1) + fig('The server refuses after all', 'Only where it did not say how many.', 0, scr(0, '', flt), 1))
BODY = rd('body.html')
for k, v in {'SLIDER': SL, 'STATES': STATES}.items():
    assert f'<!--{k}-->' in BODY, k
    BODY = BODY.replace(f'<!--{k}-->', v)
assert '—' not in BODY and '–' not in BODY
IMGS = ':root{' + ''.join(f'--i{n}:url(data:image/webp;base64,{b64(os.path.join(H, n + ".webp"))});' for n in ('bench', 'face', 'both', 'one')) + '}'
SW = '''{const b=document.body;const set=(t,s)=>{b.dataset.v=t+s;for(const x of document.querySelectorAll('.seg button'))x.setAttribute('aria-pressed',String(x.dataset.t===t||x.dataset.s===s))};
for(const x of document.querySelectorAll('.seg button'))x.addEventListener('click',()=>set(x.dataset.t||b.dataset.v.slice(0,2),x.dataset.s||b.dataset.v.slice(2)))}'''
page = f'''<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><title>Changing a picture with a photo</title>
<meta name="claude:search" content="Design proposal for the Caboose app: changing a made picture with a second picture, such as a face from a photo. Phone mockups for Android and iPhone, today and then on a slider, light and dark, normal and largest text, with two questions to decide.">
<meta name="viewport" content="width=device-width,initial-scale=1"><style>{fonts}{rd("base.css")}{rd("extra.css")}{IMGS}</style></head><body data-v="lt0">{BODY}<script>{rd("page.js")}{SW}</script></body></html>'''
open(os.path.join(H, 'index.html'), 'w', encoding='utf-8').write(page)
