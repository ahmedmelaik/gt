"""
يسحب قائمة الأدوية المسجلة من موقع هيئة الغذاء والدواء
https://www.sfda.gov.sa/en/drugs-list
ويكتبها في app/src/main/assets/sfda.json بالشكل:
[[الاسم العلمي, الاسم التجاري, التركيز, الشكل, السعر, id,
  وحدة التركيز, نوع العبوة, حجم العبوة, الحجم, وحدة الحجم, طريقة الاستخدام,
  الوضع القانوني, حالة التسويق, رقم التسجيل, المصنع, الوكيل], ...]
التفاصيل بتتسحب من صفحة كل دوا، وبنعيد استخدام القديم لو موجود
(FULL=1 عشان يسحب التفاصيل كلها من الأول).
"""
import json, os, re, sys, time
from concurrent.futures import ThreadPoolExecutor
import requests
from bs4 import BeautifulSoup

BASE = "https://www.sfda.gov.sa/en/drugs-list?page={}"
OUT = "app/src/main/assets/sfda.json"
S = requests.Session()
S.headers["User-Agent"] = "Mozilla/5.0 (GtinSearch app; drug list sync)"

def get(page):
    for i in range(5):
        try:
            r = S.get(BASE.format(page), timeout=40)
            if r.status_code == 200:
                return r.text
            print(f"page {page}: HTTP {r.status_code}", file=sys.stderr)
        except Exception as e:
            print(f"page {page}: {e}", file=sys.stderr)
        time.sleep(2 * (i + 1))
    return None

DETAIL = "https://www.sfda.gov.sa/en/details_data?nid=17582&id={}&page={}&row={}"
FIELDS = ["Strength Unit", "Package Type", "Package Size", "Size", "Size Unit",
          "Route of Administration", "Legal Status", "Marketing Status",
          "Register Number", "Manufacturers", "Agents"]
ALIASES = {"Manufacturer Name": "Manufacturers", "Manufacturers Name": "Manufacturers",
           "Agent Name": "Agents", "Agent": "Agents", "Registration Number": "Register Number"}

def get_url(url):
    for i in range(4):
        try:
            r = S.get(url, timeout=40)
            if r.status_code == 200:
                return r.text
        except Exception:
            pass
        time.sleep(2 * (i + 1))
    return None

def details(html):
    soup = BeautifulSoup(html, "html.parser")
    d = {}
    for tr in soup.select("tr"):
        cells = [re.sub(r"\s+", " ", c.get_text(" ", strip=True)) for c in tr.find_all(["th", "td"])]
        cells = [c for c in cells if c != ""] if len(cells) > 2 else cells
        if len(cells) >= 2:
            k = cells[0].rstrip(":").strip()
            d[ALIASES.get(k, k)] = cells[1]
    return d

def rows(html):
    soup = BeautifulSoup(html, "html.parser")
    out = []
    for tr in soup.select("table tr"):
        tds = tr.find_all("td")
        if len(tds) < 5:
            continue
        t = [re.sub(r"\s+", " ", td.get_text(" ", strip=True)) for td in tds]
        a = tr.find("a", href=re.compile(r"details_data"))
        m = re.search(r"[?&]id=([^&]+)", a["href"]) if a else None
        out.append([t[0], t[1], t[2], t[3], t[4], m.group(1) if m else ""])
    return out

def last_page(html):
    soup = BeautifulSoup(html, "html.parser")
    nums = [int(m.group(1)) for a in soup.find_all("a", href=True)
            for m in [re.search(r"[?&]page=(\d+)", a["href"])] if m]
    return max(nums) if nums else 0

first = get(0)
if not first:
    sys.exit("ما قدرتش أوصل لموقع الهيئة")
last = last_page(first)
if last < 5:
    last = 800  # لو ما لقيناش الترقيم، نجرب لحد 800 ونشيل الصفحات الفاضية/المكررة
print("آخر صفحة:", last)

def job(p):
    h = first if p == 0 else get(p)
    time.sleep(0.2)
    if not h:
        return None
    rs = rows(h)
    for i, r in enumerate(rs):
        r.append((p, i))
    return rs

with ThreadPoolExecutor(4) as ex:
    results = list(ex.map(job, range(last + 1)))

failed = [i for i, r in enumerate(results) if r is None]
print("أول صف:", results[0][:1] if results and results[0] else None)
data, seen = [], set()
for r in results:
    for row in r or []:
        key = row[5] or tuple(row[:5])
        if key in seen:
            continue
        seen.add(key)
        data.append(row)

print(f"أدوية: {len(data)} — صفحات فشلت: {len(failed)} {failed[:20]}")
if len(data) < 1000:
    sys.exit("البيانات قليلة بشكل غريب، مش هكتب الملف")

# ---- التفاصيل ----
old = {}
if os.path.exists(OUT) and os.environ.get("FULL") != "1":
    try:
        for r in json.load(open(OUT, encoding="utf-8")):
            if len(r) > 6 and r[5] and any(r[6:]):
                old[r[5]] = r[6:]
    except Exception:
        pass
need = [r for r in data if r[5] and r[5] not in old]
print(f"تفاصيل محفوظة: {len(old)} — هتتسحب: {len(need)}")

def djob(r):
    page, row = r[6]
    h = get_url(DETAIL.format(r[5], page, row))
    time.sleep(0.15)
    return r[5], (details(h) if h else None)

got, bad, done = {}, 0, 0
with ThreadPoolExecutor(6) as ex:
    for id_, d in ex.map(djob, need):
        done += 1
        if d:
            got[id_] = [d.get(f, "") for f in FIELDS]
            if len(got) == 1:
                print("مثال تفاصيل:", json.dumps(d, ensure_ascii=False)[:600])
        else:
            bad += 1
        if done % 500 == 0:
            print(f"  {done}/{len(need)}", flush=True)
print(f"تفاصيل اتسحبت: {len(got)} — فشلت: {bad}")
for r in data:
    r.pop(6)  # (page,row)
    r.extend(got.get(r[5]) or old.get(r[5]) or [""] * len(FIELDS))
data.sort(key=lambda x: (x[0].upper(), x[1].upper()))
with open(OUT, "w", encoding="utf-8") as f:
    f.write("[\n" + ",\n".join(json.dumps(r, ensure_ascii=False) for r in data) + "\n]\n")
