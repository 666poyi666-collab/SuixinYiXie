import json
import sys

import pymupdf


def main() -> int:
    if len(sys.argv) != 5:
        print(json.dumps({"error": "usage: render_page.py <pdf> <page> <width> <out.png>"}))
        return 2
    pdf_path, page_text, width_text, out_path = sys.argv[1:5]
    page_number = int(page_text)
    width = max(240, min(2400, int(width_text)))
    with pymupdf.open(pdf_path) as doc:
        if page_number < 1 or page_number > len(doc):
            raise ValueError(f"page {page_number} out of range 1..{len(doc)}")
        page = doc[page_number - 1]
        scale = width / page.rect.width
        pixmap = page.get_pixmap(
            matrix=pymupdf.Matrix(scale, scale),
            colorspace=pymupdf.csRGB,
            alpha=False,
        )
        pixmap.save(out_path)
        print(
            json.dumps(
                {
                    "page": page_number,
                    "pageCount": len(doc),
                    "width": pixmap.width,
                    "height": pixmap.height,
                }
            )
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
