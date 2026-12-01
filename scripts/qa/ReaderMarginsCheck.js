async page => {
    // At this width the reader's 3vw margin is fractional.
    await page.setViewportSize({width: 390, height: 680});
    for (const mode of ['slide', 'cover', 'curl', 'scroll']) {
        await page.goto('http://127.0.0.1:18093/index.html');
        await page.evaluate(mode => {
            reader.setEnvironment({scale: 1, dark: false, settings: {mode}});
            reader.setChapter({id: 'margins', title: '第一章 山居', index: 0, total: 1, anchor: 17000,
                text: '沿着石阶走到山脚，抬头看见远处青山。'.repeat(1200) + '\n天晴。'});
        }, mode);
        await page.waitForFunction(() => !document.documentElement.hasAttribute('data-starting'));
        const article = page.locator('#sheet article:visible').first();
        await article.evaluate((node, mode) => {
            const box = node.closest('#sheet').getBoundingClientRect();
            const range = document.createRange();
            range.selectNodeContents(node.querySelector('p'));
            const fullLines = Array.from(range.getClientRects()).slice(1, -1).filter(r =>
                r.right > box.left && r.left < box.right && r.top >= box.top && r.bottom <= box.bottom);
            const balanced = fullLines.length > 0 && fullLines.every(r =>
                Math.abs((r.left - box.left) - (box.right - r.right)) < 0.5);
            if (!balanced) throw Error(mode + ' has uneven margins on wrapped lines');
            range.selectNodeContents(node.lastElementChild);
            if (range.getBoundingClientRect().width >= box.width / 2) throw Error(mode + ' stretched a short paragraph');
        }, mode);
    }
    return 'Passed reader margin checks in all four modes';
}
