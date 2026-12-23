# Redesign: clean and professional

Anuj asked for a better design on 23 Dec. He rejected three themed directions (exam paper, railway map, signals) and chose "clean and professional, like Stripe, Notion or Apple".

## Rules
- **White pages, hairlines, no boxes inside boxes.** A card has one thin border and no shadow. Only the landing page's product window casts a shadow.
- **One ink colour** for text, buttons and the selected state. No purple.
- **Colour means something:** orange (`--run-yours`) is the student's run, green (`--run-correct`) is the correct run. Text uses the darker `--bad` and `--good`, which pass contrast.
- **Type:** Geist, and Geist Mono for code. Large headings with tight spacing; no small capitals.
- **One graphic:** `js/strands.js`, two bundles of fine lines that part at the first difference. It is on the landing and login pages only.
- **Code is light everywhere,** the Monaco editor included.

## References studied
Stripe and Notion (large type, one rich image, the real product shown big), Boot.dev, Exercism and Brilliant, and TraceDiff (arXiv 1708.03786), a research tool that compares a wrong and a correct run. Nothing was copied; the graphic and layouts are our own.
