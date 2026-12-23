SKILL: ui-ux-craft
TRIGGERS: ui, ux, desain, design, warna, layout, tombol, tema, dark mode, antislop, kepotong, responsif
# UI & UX Craft (Anti-Slop)
1. Prioritaskan hirarki visual bersih, spasi proporsional, dan kontras teks terbaca (WCAG AA) di layar kecil (`360dp`) hingga lebar.
2. Cegah teks kepotong/overflow: jangan menjejalkan label teks panjang bersama banyak ikon di satu baris `HorizontalScrollView` sempit.
3. Target sentuh interaktif minimal `40dp-48dp` dengan umpan balik jelas (ripple/scale).
4. Hormati keyboard/IME inset (`systemBars` dipisah dari `ime`) agar sheet, popup, dan tombol bawah tidak tertutup atau terpotong tengah layar.
5. Hindari dekorasi kosong, warna neon berlebihan, dan duplikasi informasi; tampilkan state kosong yang jelas dengan aksi berikutnya.
