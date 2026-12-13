"""
يسحب قائمة الأدوية المسجلة من موقع هيئة الغذاء والدواء
https://www.sfda.gov.sa/en/drugs-list
ويكتبها في app/src/main/assets/sfda.json بالشكل:
[[الاسم العلمي, الاسم التجاري, التركيز, الشكل, السعر, id], ...]
"""
import json, re, sys, time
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
    return rows(h) if h else None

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
data.sort(key=lambda x: (x[0].upper(), x[1].upper()))
with open(OUT, "w", encoding="utf-8") as f:
    f.write("[\n" + ",\n".join(json.dumps(r, ensure_ascii=False) for r in data) + "\n]\n")
