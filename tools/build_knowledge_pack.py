#!/usr/bin/env python3
"""
Solace Offline Knowledge Pack Builder (SQLite FTS5)
Authors: Vaehl & Vane (Gemini)

Fetches clean, verified article abstracts from Wikipedia's official MediaWiki API
and packs them into a compact, 0-RAM SQLite FTS5 database (.db) for Solace.

Usage:
  python tools/build_knowledge_pack.py --out vaehl_world_pack.db
  adb push vaehl_world_pack.db /sdcard/Android/data/com.vaehl.solace/files/knowledge/
"""

import argparse
import datetime
import json
import os
import re
import sqlite3
import time
import urllib.parse
import urllib.request

USER_AGENT = "Solace-KnowledgePackBuilder/0.6 (https://github.com/sodamonster01/Solace)"

DOMAIN_SEEDS = {
    "Philosophy": [
        "Stoicism", "Existentialism", "Absurdism", "Epistemology", "Phenomenology (philosophy)",
        "Virtue ethics", "Utilitarianism", "Deontology", "Pragmatism", "Nihilism",
        "Philosophy of mind", "Philosophy of artificial intelligence", "Hard problem of consciousness",
        "Chinese room", "Simulation hypothesis", "Free will", "Determinism", "Compatibilism",
        "Ship of Theseus", "Occam's razor", "Gödel's incompleteness theorems", "Socratic method",
        "Marcus Aurelius", "Meditations", "Seneca the Younger", "Epictetus", "Aristotle", "Plato",
        "Immanuel Kant", "Friedrich Nietzsche", "David Hume", "Baruch Spinoza", "Ludwig Wittgenstein",
        "Søren Kierkegaard", "Jean-Paul Sartre", "Albert Camus", "Simone de Beauvoir", "Alan Watts",
        "Arthur Schopenhauer", "Martin Heidegger", "Bertrand Russell", "Karl Popper", "Thomas Kuhn",
        "Nick Bostrom", "David Chalmers", "Daniel Dennett", "Taoism", "Zen", "Buddhism",
    ],
    "Psychology": [
        "Cognitive bias", "Confirmation bias", "Dunning–Kruger effect", "Cognitive dissonance",
        "Attachment theory", "Analytical psychology", "Carl Jung", "Shadow (psychology)",
        "Flow (psychology)", "Cognitive behavioral therapy", "Acceptance and commitment therapy",
        "Mindfulness", "Behavioral economics", "Prospect theory", "Daniel Kahneman",
        "System 1 and System 2 thinking", "Dopamine", "Neuroplasticity", "Memory consolidation",
        "Rapid eye movement sleep", "Habit (psychology)", "Learned helplessness", "Locus of control",
        "Impostor syndrome", "Maslow's hierarchy of needs", "Viktor Frankl", "Logotherapy",
        "Evolutionary psychology", "Social proof", "Framing effect (psychology)", "Anchoring effect",
        "Availability heuristic", "Sunk cost", "Emotional intelligence", "Intrinsic motivation",
        "Self-determination theory", "Executive functions", "Working memory", "Metacognition",
        "Psychological resilience", "Stoic psychology", "Polyvagal theory", "Exposure therapy",
    ],
    "Geopolitics": [
        "Geopolitics", "Realpolitik", "Thucydides Trap", "Soft power", "Nuclear deterrence",
        "Russo-Ukrainian War", "Gaza war", "Iran–Israel proxy conflict", "Cross-strait relations",
        "Territorial disputes in the South China Sea", "Sudanese civil war (2023–present)",
        "Red Sea crisis", "NATO", "BRICS", "European Union", "AUKUS", "Quadrilateral Security Dialogue",
        "TSMC", "Semiconductor industry", "Strait of Hormuz", "Strait of Malacca",
        "Belt and Road Initiative", "Arctic policy", "Korean conflict", "Cyberwarfare",
        "Hybrid warfare", "Asymmetric warfare", "Economic sanctions", "Bretton Woods system",
        "Petrodollar recycling", "Cold War", "Cuban Missile Crisis", "Fall of the Berlin Wall",
        "Arab Spring", "Syrian civil war", "Yemeni civil war (2014–present)", "Sahel",
        "ASEAN", "African Union", "United Nations Security Council", "International Criminal Court",
    ],
    "Documentaries": [
        "AlphaGo (film)", "The Thinking Game", "iHuman", "Coded Bias", "The Social Dilemma",
        "Lo and Behold, Reveries of the Connected World", "The Great Hack", "Citizenfour",
        "HyperNormalisation", "The Century of the Self", "Bitter Lake (film)", "Free Solo",
        "My Octopus Teacher", "Jiro Dreams of Sushi", "20 Days in Mariupol", "Navalny (film)",
        "Fire of Love (2022 film)", "13th (film)", "Won't You Be My Neighbor? (film)",
        "Cosmos: A Personal Voyage", "Planet Earth (2006 TV series)", "Planet Earth II",
        "The Vietnam War (TV series)", "The Civil War (miniseries)", "Ken Burns",
        "Werner Herzog", "Adam Curtis", "Errol Morris", "The Fog of War", "The Act of Killing",
        "Searching for Sugar Man", "Icarus (2017 film)", "Inside Job (2010 film)",
        "Won't You Be My Neighbor?", "Summer of Soul", "Blackfish (film)", "Grizzly Man",
    ],
    "Gaming & WoW": [
        "World of Warcraft", "World of Warcraft Classic", "Warcraft", "Blizzard Entertainment",
        "Arthas Menethil", "Azeroth", "Massively multiplayer online role-playing game",
        "Role-playing video game", "Game design", "Emergent gameplay", "Procedural generation",
        "Roguelike", "Metroidvania", "Soulslike", "Ludonarrative dissonance",
        "Baldur's Gate 3", "Elden Ring", "The Elder Scrolls III: Morrowind", "Chrono Trigger",
        "Half-Life (video game)", "Dwarf Fortress", "Factorio", "Disco Elysium",
        "The Witcher 3: Wild Hunt", "Diablo II", "StarCraft", "Minecraft", "Hollow Knight",
        "Hades (video game)", "Outer Wilds", "Subnautica", "Portal (video game)",
        "Dark Souls", "EverQuest", "Ultima Online", "Dungeons & Dragons",
    ],
    "Dev & AI": [
        "Kotlin (programming language)", "Jetpack Compose", "Android (operating system)",
        "Android NDK", "Vulkan", "SQLite", "Full-text search", "Lua (programming language)",
        "Large language model", "Transformer (deep learning architecture)", "Attention (machine learning)",
        "Diffusion model", "Stable Diffusion", "Retrieval-augmented generation", "Vector database",
        "Word embedding", "Okapi BM25", "Quantization (signal processing)", "Low-rank adaptation",
        "Whisper (speech recognition system)", "Speech synthesis", "ONNX", "TensorFlow Lite",
        "Google Tensor", "Obsidian (software)", "Tailscale", "WireGuard", "Git",
        "Coroutine", "Concurrency (computer science)", "Garbage collection (computer science)",
        "REST", "WebSocket", "Cryptographic hash function", "Public-key cryptography",
        "Open-source software", "Linux kernel", "POSIX", "ELF (file format)",
    ],
}

DOMAIN_SEARCH_QUERIES = {
    "Philosophy": ["continental philosophy", "ethics philosophy", "eastern philosophy"],
    "Psychology": ["cognitive psychology concepts", "psychotherapy approaches", "social psychology experiments"],
    "Geopolitics": ["2024 geopolitical conflict", "2025 international relations", "global trade chokepoints"],
    "Documentaries": ["artificial intelligence documentary film", "best documentary films 2023 2024 2025", "science documentary series"],
    "Gaming & WoW": ["World of Warcraft expansions", "classic RPG video games", "video game design mechanics"],
    "Dev & AI": ["open weight large language models", "on-device machine learning android", "software architecture patterns"],
}

YEAR_REGEX = re.compile(r"\b(19[5-9]\d|20[0-2]\d)\b")


def http_get_json(url: str) -> dict:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "application/json"})
    with urllib.request.urlopen(req, timeout=15) as resp:
        return json.loads(resp.read().decode("utf-8"))


def expand_titles(query: str, limit: int = 12) -> list[str]:
    enc = urllib.parse.quote(query)
    url = f"https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch={enc}&srlimit={limit}&format=json&utf8=1"
    try:
        data = http_get_json(url)
        return [item["title"] for item in data.get("query", {}).get("search", []) if item.get("title")]
    except Exception:
        return []


def fetch_extracts_batch(titles: list[str]) -> list[tuple[str, str]]:
    joined = "|".join(titles)
    params = urllib.parse.urlencode({
        "action": "query",
        "prop": "extracts",
        "exintro": "1",
        "explaintext": "1",
        "exsentences": "4",
        "redirects": "1",
        "titles": joined,
        "format": "json",
        "utf8": "1",
    })
    url = f"https://en.wikipedia.org/w/api.php?{params}"
    data = http_get_json(url)
    pages = data.get("query", {}).get("pages", {})
    out = []
    for _, p in pages.items():
        if "missing" in p:
            continue
        title = (p.get("title") or "").strip()
        extract = re.sub(r"\s+", " ", (p.get("extract") or "")).strip()
        if title and len(extract) >= 50:
            out.append((title, extract[:900]))
    return out


def infer_year(title: str, summary: str) -> int:
    # Prefer year in title (e.g., "(2024 film)"), else first realistic modern year in summary
    m_title = YEAR_REGEX.search(title)
    if m_title:
        return int(m_title.group(1))
    years = [int(y) for y in YEAR_REGEX.findall(summary[:260])]
    if years:
        return max(years) if any(y >= 2015 for y in years) else years[0]
    return 0


def build_pack(out_path: str, expand: bool = True) -> None:
    if os.path.exists(out_path):
        os.remove(out_path)

    conn = sqlite3.connect(out_path)
    cur = conn.cursor()
    cur.execute("PRAGMA journal_mode=DELETE;")
    cur.execute("PRAGMA page_size=4096;")
    cur.execute("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT);")
    cur.execute(
        """
        CREATE TABLE articles (
            id INTEGER PRIMARY KEY,
            title TEXT NOT NULL UNIQUE,
            domain TEXT NOT NULL,
            year INTEGER DEFAULT 0,
            summary TEXT NOT NULL,
            tags TEXT DEFAULT '',
            source TEXT DEFAULT 'Wikipedia'
        );
        """
    )
    cur.execute(
        """
        CREATE VIRTUAL TABLE articles_fts USING fts5(
            title, domain, tags, summary,
            content='articles', content_rowid='id',
            tokenize='porter unicode61'
        );
        """
    )

    inserted = 0
    seen_titles = set()

    for domain, seeds in DOMAIN_SEEDS.items():
        titles = list(seeds)
        if expand:
            for q in DOMAIN_SEARCH_QUERIES.get(domain, []):
                titles.extend(expand_titles(q, limit=12))
                time.sleep(0.1)

        # Deduplicate while preserving order
        unique_titles = []
        seen_local = set()
        for t in titles:
            key = t.lower().strip()
            if key and key not in seen_local:
                seen_local.add(key)
                unique_titles.append(t)

        print(f"[{domain}] Fetching {len(unique_titles)} candidate articles...")
        for i in range(0, len(unique_titles), 20):
            batch = unique_titles[i : i + 20]
            try:
                rows = fetch_extracts_batch(batch)
            except Exception as exc:
                print(f"  Batch warning ({domain}): {exc}")
                continue
            for title, summary in rows:
                tkey = title.lower()
                if tkey in seen_titles:
                    continue
                seen_titles.add(tkey)
                yr = infer_year(title, summary)
                cur.execute(
                    "INSERT OR IGNORE INTO articles (title, domain, year, summary, tags, source) VALUES (?, ?, ?, ?, ?, ?)",
                    (title, domain, yr, summary, domain.lower(), "Wikipedia"),
                )
                if cur.rowcount > 0:
                    inserted += 1
            time.sleep(0.12)

    cur.execute("INSERT INTO articles_fts(articles_fts) VALUES('rebuild');")
    cur.execute("INSERT INTO articles_fts(articles_fts) VALUES('optimize');")

    now_iso = datetime.datetime.now().strftime("%Y-%m-%d")
    meta_rows = [
        ("pack_name", "Vaehl Curated World Pack"),
        ("description", "Offline Wikipedia abstracts across Philosophy, Psychology, Geopolitics, Documentaries, Gaming/WoW & Dev/AI."),
        ("domains", " · ".join(DOMAIN_SEEDS.keys())),
        ("article_count", str(inserted)),
        ("built_at", now_iso),
        ("schema_version", "1"),
    ]
    cur.executemany("INSERT INTO meta (key, value) VALUES (?, ?)", meta_rows)
    conn.commit()
    cur.execute("VACUUM;")
    conn.close()

    size_kb = os.path.getsize(out_path) / 1024.0
    print(f"\nDONE -> {out_path} ({inserted} articles, {size_kb:.1f} KB)")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default="vaehl_world_pack.db", help="Output SQLite FTS5 .db path")
    ap.add_argument("--no-expand", action="store_true", help="Only fetch seed titles without search expansion")
    args = ap.parse_args()
    build_pack(args.out, expand=not args.no_expand)
