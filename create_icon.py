import os
import shutil
import subprocess
import sys
import tempfile
from PIL import Image, ImageDraw


def _create_icns_mac(output_img, icns_path="app_icon.icns"):
    """Generate macOS .icns using iconutil on darwin, falling back to Pillow."""
    if sys.platform == "darwin" and shutil.which("iconutil"):
        tmp_dir = tempfile.mkdtemp()
        iconset_dir = os.path.join(tmp_dir, "app_icon.iconset")
        os.makedirs(iconset_dir, exist_ok=True)
        try:
            sizes = [
                ("icon_16x16.png", 16),
                ("icon_16x16@2x.png", 32),
                ("icon_32x32.png", 32),
                ("icon_32x32@2x.png", 64),
                ("icon_128x128.png", 128),
                ("icon_128x128@2x.png", 256),
                ("icon_256x256.png", 256),
                ("icon_256x256@2x.png", 512),
                ("icon_512x512.png", 512),
                ("icon_512x512@2x.png", 1024),
            ]
            resampling = getattr(Image, "Resampling", Image).LANCZOS
            for filename, dim in sizes:
                resized = output_img.resize((dim, dim), resampling)
                resized.save(os.path.join(iconset_dir, filename), format="PNG")

            subprocess.run(
                ["iconutil", "-c", "icns", iconset_dir, "-o", icns_path],
                check=True,
            )
            return
        finally:
            shutil.rmtree(tmp_dir, ignore_errors=True)

    output_img.save(icns_path, format="ICNS")


def create_app_icon():
    size = 512
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)

    # Draw rounded rectangle container (Apple HIG App Icon shape)
    rect_margin = 32
    corner_radius = 96
    
    # Draw smooth gradient background
    for y in range(rect_margin, size - rect_margin):
        ratio = (y - rect_margin) / float(size - 2 * rect_margin)
        r = int(79 + ratio * (49 - 79))
        g = int(70 + ratio * (46 - 70))
        b = int(229 + ratio * (129 - 229))
        draw.line([(rect_margin, y), (size - rect_margin, y)], fill=(r, g, b, 255))

    # Mask to rounded rectangle
    mask = Image.new("L", (size, size), 0)
    mask_draw = ImageDraw.Draw(mask)
    mask_draw.rounded_rectangle([rect_margin, rect_margin, size - rect_margin, size - rect_margin], radius=corner_radius, fill=255)
    
    output_img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    output_img.paste(img, (0, 0), mask=mask)
    out_draw = ImageDraw.Draw(output_img)

    # Draw Financial Growth Chart Bars & Trend Arrow
    bar_width = 44
    gap = 24
    start_x = 136
    base_y = 370

    # Bar 1 (Left - Indigo)
    out_draw.rounded_rectangle([start_x, base_y - 80, start_x + bar_width, base_y], radius=8, fill=(199, 210, 254, 230))
    
    # Bar 2 (Middle - Cyan)
    out_draw.rounded_rectangle([start_x + bar_width + gap, base_y - 140, start_x + 2*bar_width + gap, base_y], radius=8, fill=(147, 197, 253, 240))
    
    # Bar 3 (Right - Emerald Growth)
    out_draw.rounded_rectangle([start_x + 2*(bar_width + gap), base_y - 210, start_x + 3*bar_width + 2*gap, base_y], radius=8, fill=(52, 211, 153, 255))

    # Trending Arrow Line
    points = [
        (130, base_y - 70),
        (start_x + bar_width + 10, base_y - 145),
        (start_x + 2*bar_width + gap + 10, base_y - 200),
        (370, base_y - 260)
    ]
    out_draw.line(points, fill=(255, 255, 255, 255), width=12)

    # Arrowhead
    arrowhead = [(370, base_y - 260), (335, base_y - 260), (370, base_y - 225)]
    out_draw.polygon(arrowhead, fill=(255, 255, 255, 255))

    # Save PNG
    output_img.save("app_icon.png", format="PNG")
    
    # Save Multi-size ICO
    icon_sizes = [(256, 256), (128, 128), (64, 64), (48, 48), (32, 32), (16, 16)]
    output_img.save("app_icon.ico", format="ICO", sizes=icon_sizes)

    # Save macOS ICNS
    _create_icns_mac(output_img, "app_icon.icns")
    print("app_icon.ico, app_icon.png, and app_icon.icns created successfully!")

if __name__ == "__main__":
    create_app_icon()
