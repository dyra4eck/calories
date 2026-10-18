#!/usr/bin/env python3
"""Проверка встроенной базы продуктов (app/src/main/assets/foods/*.tsv).

Ловит опечатки: калорийность должна сходиться с БЖУ по коэффициентам
Атуотера (4/9/4 ккал на грамм) с допуском max(10 ккал, 15%). Для алкоголя
(синоним «алкоголь») проверка калорий пропускается — его калории не из БЖУ.
"""
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/assets/foods"


def main() -> int:
    errors = []
    names = {}
    count = 0
    for path in sorted(ROOT.glob("*.tsv")):
        for line_no, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            where = f"{path.name}:{line_no}"
            parts = line.split(";")
            if len(parts) not in (5, 6):
                errors.append(f"{where}: ожидалось 5–6 полей, получено {len(parts)}")
                continue
            name = parts[0].strip()
            try:
                kcal, protein, fat, carbs = (float(x) for x in parts[1:5])
            except ValueError:
                errors.append(f"{where}: не число в КБЖУ")
                continue
            count += 1
            key = name.lower().replace("ё", "е")
            if key in names:
                errors.append(f"{where}: дубль «{name}» (уже в {names[key]})")
            names[key] = where
            if min(kcal, protein, fat, carbs) < 0 or kcal > 900 or protein + fat + carbs > 100.5:
                errors.append(f"{where}: невозможные значения у «{name}»")
            keywords = parts[5] if len(parts) == 6 else ""
            if "алкоголь" in keywords:
                continue
            atwater = protein * 4 + fat * 9 + carbs * 4
            if abs(atwater - kcal) > max(10.0, kcal * 0.15):
                errors.append(
                    f"{where}: «{name}» {kcal:g} ккал, а по БЖУ выходит {atwater:.0f}"
                )
    for error in errors:
        print(error)
    print(f"Продуктов: {count}, ошибок: {len(errors)}")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
