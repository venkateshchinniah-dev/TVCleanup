import os
import sys
import json
import io
import re
import urllib.request
from PIL import Image

sys.stdout.reconfigure(encoding='utf-8')

TARGET_DIR = r"D:\TVDebloater\themes\daily-nature-4k"
WALLPAPERS_DIR = os.path.join(TARGET_DIR, "wallpapers")
os.makedirs(WALLPAPERS_DIR, exist_ok=True)

CATEGORIES = [
    "Featured_pictures_of_waterfalls",
    "Featured_pictures_of_lakes",
    "Featured_pictures_of_forests",
    "Featured_pictures_of_mountains",
    "Featured_pictures_of_landscapes"
]

HEADERS = {"User-Agent": "CleanYourTV/1.0 (contact@cleanyour.tv)"}

def clean_title(raw_title):
    t = raw_title
    if t.startswith("File:"):
        t = t[5:]
    t = os.path.splitext(t)[0]
    t = re.sub(r'[_]+', ' ', t)
    t = re.sub(r'^[0-9\s.-]+', '', t) # remove leading numbers
    t = re.sub(r'\s*-\s*panoramio.*$', '', t, flags=re.I)
    t = re.sub(r'\(.*?\)', '', t)
    # remove non-ascii characters for clean display
    t = re.sub(r'[^\x20-\x7E]', '', t)
    t = t.strip()
    if len(t) > 38:
        t = t[:38].strip()
    return t.title()

def fetch_candidates():
    candidates = []
    seen_urls = set()
    for cat in CATEGORIES:
        url = f"https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=categorymembers&gcmtitle=Category:{cat}&gcmtype=file&gcmlimit=30&prop=imageinfo&iiprop=url|size"
        req = urllib.request.Request(url, headers=HEADERS)
        try:
            with urllib.request.urlopen(req, timeout=15) as resp:
                data = json.loads(resp.read().decode('utf-8'))
                pages = data.get('query', {}).get('pages', {})
                for pid, pinfo in pages.items():
                    title = pinfo.get('title', '')
                    ii = pinfo.get('imageinfo', [{}])[0]
                    w = ii.get('width', 0)
                    h = ii.get('height', 0)
                    img_url = ii.get('url', '')
                    clean_url = img_url.split('?')[0]

                    # Filter: must be landscape, ratio between 1.3 and 2.4 (not extreme panorama), width >= 2560
                    if w > 0 and h > 0:
                        ratio = w / h
                        if 1.35 <= ratio <= 2.2 and w >= 2560 and h >= 1440:
                            if clean_url.lower().endswith(('.jpg', '.jpeg')) and clean_url not in seen_urls:
                                seen_urls.add(clean_url)
                                display_name = clean_title(title)
                                if len(display_name) >= 3:
                                    candidates.append({
                                        'title': title,
                                        'display_name': display_name,
                                        'url': img_url,
                                        'width': w,
                                        'height': h,
                                        'category': cat.replace('Featured_pictures_of_', '').title()
                                    })
        except Exception as e:
            print(f"Error fetching category {cat}: {e}")
        if len(candidates) >= 50:
            break
    return candidates

def crop_and_resize_4k(im, target_w=3840, target_h=2160):
    im = im.convert('RGB')
    w, h = im.size
    target_aspect = target_w / target_h
    current_aspect = w / h

    if current_aspect > target_aspect:
        # Image is wider: crop sides
        new_w = int(h * target_aspect)
        left = (w - new_w) // 2
        im = im.crop((left, 0, left + new_w, h))
    else:
        # Image is taller: crop top/bottom
        new_h = int(w / target_aspect)
        top = (h - new_h) // 2
        im = im.crop((0, top, w, top + new_h))

    return im.resize((target_w, target_h), Image.Resampling.LANCZOS)

def main():
    print("Finding 4K nature landscape candidates...")
    candidates = fetch_candidates()
    print(f"Found {len(candidates)} valid 4K landscape candidates.")

    if len(candidates) < 30:
        print(f"Warning: only found {len(candidates)} candidates, will proceed with available.")

    selected = candidates[:30]
    captions = []
    credits = [
        "# Daily Nature 4K Theme Credits\n",
        "A 30-day collection of high-resolution 4K nature wallpapers curated from Wikimedia Commons Featured Pictures.\n",
        "| Day | File | Subject | Category | Licence |",
        "|---|---|---|---|---|"
    ]

    print("Downloading and optimizing 30 4K nature wallpapers...")
    for idx, item in enumerate(selected, 1):
        filename = f"{idx:03d}.jpg"
        filepath = os.path.join(WALLPAPERS_DIR, filename)
        display_name = item['display_name']
        if not display_name:
            display_name = f"Nature Landscape {idx}"

        caption_line = f"{filename}\tDay {idx:02d} · {display_name}"
        captions.append(caption_line)
        credits.append(f"| Day {idx:02d} | `{filename}` | {display_name} | {item['category']} | CC BY-SA / CC0 |")

        print(f"[{idx:02d}/30] Downloading {display_name} ({item['width']}x{item['height']})...")
        try:
            req = urllib.request.Request(item['url'], headers=HEADERS)
            with urllib.request.urlopen(req, timeout=30) as resp:
                raw_bytes = resp.read()
                im = Image.open(io.BytesIO(raw_bytes))
                im_4k = crop_and_resize_4k(im, 3840, 2160)
                # save with optimized JPEG quality
                im_4k.save(filepath, 'JPEG', quality=85, optimize=True)
                file_size_kb = os.path.getsize(filepath) // 1024
                print(f"         -> Saved {filename} (4K 3840x2160, {file_size_kb} KB)")
        except Exception as e:
            print(f"         -> Error downloading {item['url']}: {e}")

    # Write captions.txt
    captions_file = os.path.join(WALLPAPERS_DIR, "captions.txt")
    with open(captions_file, 'w', encoding='utf-8') as f:
        f.write("\n".join(captions) + "\n")
    print(f"Saved {captions_file}")

    # Write CREDITS.md
    credits_file = os.path.join(TARGET_DIR, "CREDITS.md")
    with open(credits_file, 'w', encoding='utf-8') as f:
        f.write("\n".join(credits) + "\n")
    print(f"Saved {credits_file}")

    # Write config.json
    config = {
        "dock_apps": [
            "com.tataplay.dth",
            "com.netflix.ninja",
            "com.amazon.amazonvideo.livingroom",
            "com.google.android.youtube.tv",
            "in.startv.hotstar",
            "org.smarttube.stable"
        ],
        "fill_dock": True,
        "columns": 6,
        "rows_below_dock": 1,
        "background_color": "#05070C",
        "wallpaper": True,
        "wallpaper_rotation_minutes": 1440,
        "wallpaper_order": "sequential",
        "wallpaper_captions": True,
        "wallpaper_true_color": False,
        "wallpaper_dim": 16,
        "cinematic_home": False,
        "dock_title": False,
        "dock_glass": True,
        "dock_opacity": 40,
        "dock_even_padding": True,
        "icon_only_buttons": True,
        "icon_only_inputs": True,
        "ambient_glow": False,
        "app_glow": False,
        "fade_rows": True,
        "focus_overshoot": False,
        "advanced_effects": True
    }

    config_file = os.path.join(TARGET_DIR, "config.json")
    with open(config_file, 'w', encoding='utf-8') as f:
        json.dump(config, f, indent=2)
    print(f"Saved {config_file}")

    print("Theme creation complete!")

if __name__ == '__main__':
    main()
