import { open, PAGES } from './support/pages';
import { expect, test } from './support/test';

const WIDTHS = [1920, 1440, 1366, 1280, 1024, 768, 430, 390, 375, 360, 320];

for (const width of WIDTHS) {
  test(`everything fits into ${width} pixels`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    for (const [name, path] of Object.entries(PAGES)) {
      await open(page, path);
      const problems = await page.evaluate(() => {
        const found: string[] = [];
        const root = document.documentElement;
        if (root.scrollWidth > window.innerWidth) {
          found.push(`the page is ${root.scrollWidth} pixels wide`);
        }
        const amounts = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
        while (amounts.nextNode()) {
          const text = amounts.currentNode;
          const spoken = text.parentElement?.closest('.sr-only');
          if (spoken || !/\$[\d,]+\.\d{2}/.test(text.textContent ?? '')) {
            continue;
          }
          const range = document.createRange();
          range.selectNodeContents(text);
          const { left, right, width: size } = range.getBoundingClientRect();
          for (let box = text.parentElement; box && size > 1; box = box.parentElement) {
            const edges = box.getBoundingClientRect();
            const hidesText = getComputedStyle(box).overflowX !== 'visible' && edges.width > 1;
            if (hidesText && (left < edges.left - 1 || right > edges.right + 1)) {
              found.push(`the amount ${text.textContent} is cut off`);
            }
          }
        }
        return found;
      });
      expect(problems, `${name} at ${width} pixels`).toEqual([]);
    }
  });
}
