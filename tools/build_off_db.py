#!/usr/bin/env python3
"""Сборка офлайн-базы магазинных товаров из выгрузки Open Food Facts.

Вход: en.openfoodfacts.org.products.csv.gz (TSV, без кавычек).
Выход в папке OUT:
  off_ru.db.gz      — SQLite-база для приложения (StoreFoods.kt), сжатая gzip;
  off_ru.meta.json  — число товаров, размер архива, дата сборки.

Берутся товары, продающиеся в России, Беларуси и Казахстане (по countries_tags)
или произведённые там (штрих-коды 460–469, 481, 487), у которых есть название
и КБЖУ, а калорийность правдоподобно сходится с БЖУ. Если из БЖУ неизвестно
ровно одно значение, оно досчитывается из калорийности. Данные OFF — ODbL.

Запуск: python3 tools/build_off_db.py off.csv.gz out
"""
import datetime
import gzip
import json
import os
import re
import shutil
import sqlite3
import sys

COUNTRIES = {"en:russia", "en:belarus", "en:kazakhstan"}
# Префиксы GS1: Россия 460–469, Беларусь 481, Казахстан 487
CODE_PREFIXES = tuple([str(n) for n in range(460, 470)] + ["481", "487"])
FACTORS = {"protein": 4.0, "fat": 9.0, "carbs": 4.0}
NON_WORD = re.compile(r"[^a-zа-я0-9]+")
SPACES = re.compile(r"\s+")


def normalize(text: str) -> str:
    """Та же нормализация, что FoodText.normalize в приложении."""
    return NON_WORD.sub(" ", text.lower().replace("ё", "е")).strip()


def number(value: str):
    value = value.strip().replace(",", ".")
    if not value:
        return None
    try:
        result = float(value)
    except ValueError:
        return None
    return result if result == result else None  # отбрасываем NaN


def build_rows(source: str, stats: dict):
    with gzip.open(source, "rt", encoding="utf-8", errors="replace", newline="") as f:
        header = f.readline().rstrip("\r\n").split("\t")
        col = {name: i for i, name in enumerate(header)}
        required = ["code", "product_name", "brands", "countries_tags",
                    "proteins_100g", "fat_100g", "carbohydrates_100g"]
        missing = [name for name in required if name not in col]
        if missing or ("energy-kcal_100g" not in col and "energy_100g" not in col):
            sys.exit(f"В выгрузке нет нужных колонок: {missing or 'energy'}")
        scans_col = col.get("unique_scans_n")

        seen = set()
        for line in f:
            stats["lines"] += 1
            # Быстрый отсев до разбора строки: подавляющее большинство товаров не наши
            if not line.startswith(CODE_PREFIXES) and not any(c in line for c in COUNTRIES):
                continue
            row = line.rstrip("\r\n").split("\t")
            if len(row) != len(header):
                stats["malformed"] += 1
                continue
            raw_code = row[col["code"]].strip()
            by_country = bool(COUNTRIES & set(row[col["countries_tags"]].split(",")))
            by_code = len(raw_code) == 13 and raw_code.startswith(CODE_PREFIXES)
            if not by_country and not by_code:
                continue
            stats["selected"] += 1

            code = row[col["code"]].strip()
            if not code.isdigit() or not 8 <= len(code) <= 14 or code in seen:
                stats["bad_code"] += 1
                continue

            name = SPACES.sub(" ", row[col["product_name"]]).strip()
            if not 2 <= len(name) <= 120:
                stats["no_name"] += 1
                continue

            kcal = number(row[col["energy-kcal_100g"]]) if "energy-kcal_100g" in col else None
            if kcal is None and "energy_100g" in col:
                kj = number(row[col["energy_100g"]])
                kcal = kj / 4.184 if kj is not None else None
            macros = {
                "protein": number(row[col["proteins_100g"]]),
                "fat": number(row[col["fat_100g"]]),
                "carbs": number(row[col["carbohydrates_100g"]]),
            }
            missing = [key for key, value in macros.items() if value is None]
            if kcal is None:
                stats["missing_kcal"] += 1
                continue
            if len(missing) > 1:
                stats["missing_macros"] += 1
                continue
            if missing:
                # Одно неизвестное значение досчитываем из калорийности
                key = missing[0]
                known = sum(FACTORS[k] * v for k, v in macros.items() if v is not None)
                macros[key] = max(0.0, (kcal - known) / FACTORS[key])
                stats["imputed"] += 1
            protein, fat, carbs = macros["protein"], macros["fat"], macros["carbs"]
            if not (0 <= kcal <= 900 and 0 <= protein <= 100 and 0 <= fat <= 100
                    and 0 <= carbs <= 100 and protein + fat + carbs <= 105):
                stats["impossible"] += 1
                continue
            atwater = protein * 4 + fat * 9 + carbs * 4
            if abs(atwater - kcal) > max(40.0, kcal * 0.35):
                stats["inconsistent"] += 1
                continue

            brand = row[col["brands"]].split(",")[0].strip()
            if brand and brand.lower() not in name.lower():
                name = f"{name} ({brand})"

            scans = number(row[scans_col]) if scans_col is not None else None
            seen.add(code)
            yield (scans or 0, code, name, round(kcal, 1), round(protein, 1),
                   round(fat, 1), round(carbs, 1))


def main() -> None:
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    source, out_dir = sys.argv[1], sys.argv[2]
    os.makedirs(out_dir, exist_ok=True)

    stats = dict.fromkeys(["lines", "malformed", "selected", "bad_code", "no_name",
                           "missing_kcal", "missing_macros", "imputed", "impossible",
                           "inconsistent"], 0)
    # Популярные товары вперёд: приложение берёт первые совпадения по LIMIT
    rows = sorted(build_rows(source, stats), key=lambda r: -r[0])

    db_path = os.path.join(out_dir, "off_ru.db")
    if os.path.exists(db_path):
        os.remove(db_path)
    db = sqlite3.connect(db_path)
    db.execute("PRAGMA journal_mode=DELETE")
    db.execute("""CREATE TABLE products (
        code TEXT NOT NULL, name TEXT NOT NULL,
        kcal REAL NOT NULL, p REAL NOT NULL, f REAL NOT NULL, c REAL NOT NULL,
        s TEXT NOT NULL)""")
    db.executemany(
        "INSERT INTO products VALUES (?, ?, ?, ?, ?, ?, ?)",
        ((code, name, kcal, p, f, c, f" {normalize(name)} ")
         for _, code, name, kcal, p, f, c in rows),
    )
    db.execute("CREATE INDEX products_code ON products(code)")
    built = datetime.date.today().strftime("%d.%m.%Y")
    db.execute("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
    db.executemany("INSERT INTO meta VALUES (?, ?)",
                   [("count", str(len(rows))), ("built", built), ("source", "Open Food Facts, ODbL")])
    db.commit()
    db.execute("VACUUM")
    db.close()

    gz_path = db_path + ".gz"
    with open(db_path, "rb") as src, gzip.open(gz_path, "wb", compresslevel=9) as dst:
        shutil.copyfileobj(src, dst)
    size = os.path.getsize(gz_path)
    with open(os.path.join(out_dir, "off_ru.meta.json"), "w", encoding="utf-8") as meta:
        json.dump({"count": len(rows), "size": size, "built": built}, meta)

    for key, value in stats.items():
        print(f"{key}: {value}")
    print(f"Товаров в базе: {len(rows)}, база {os.path.getsize(db_path) / 1e6:.1f} МБ, "
          f"архив {size / 1e6:.1f} МБ")
    if not rows:
        sys.exit("База получилась пустой")


if __name__ == "__main__":
    main()
