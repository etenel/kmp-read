async page => {
    const check = (value, message) => { if (!value) throw Error(message); };
    await page.setViewportSize({width: 320, height: 780});
    for (const mode of ['slide', 'cover', 'curl', 'scroll']) {
        await page.goto('http://127.0.0.1:18093/index.html');
        await page.bringToFront();
        await page.evaluate(mode => {
            window.requestsForTest = [];
            window.ReaderNative = {event(raw) {
                const event = JSON.parse(raw);
                if (event.type === 'position') window.positionForTest = event;
                if (event.type === 'prepare') window.requestsForTest.push(event);
            }};
            reader.setEnvironment({scale: 1, dark: mode === 'curl',
                settings: {mode, light:{image:'river'}, dark:{image:'lotus'}}});
            reader.setChapter({id: 'one', title: '第一章', index: 0, total: 2, previous: false, next: true,
                text: '一段较长的正文，用来验证本章中途跳转和阅读进度。\n'.repeat(150)});
        }, mode);
        await page.waitForFunction(() => !document.documentElement.hasAttribute('data-starting'));
        await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));
        const progress = page.getByRole('progressbar', {name: '全书阅读进度'});
        const initial = await progress.textContent();
        const firstPage = /^1\/(\d+) 页 · \d+(\.\d{1,2})?%$/.exec(initial);
        check(await progress.isVisible() && firstPage && Number(firstPage[1]) > 2 && !await page.locator('#next').isVisible(), mode + ' resting footer');
        if (mode === 'scroll') {
            await page.locator('#sheet').evaluate(el => { el.scrollTop = el.clientHeight + 2; });
        } else {
            await page.keyboard.press('ArrowRight');
        }
        await page.waitForFunction(initial => document.querySelector('#progress').textContent !== initial, initial);
        check((await progress.innerText()).startsWith('2/' + firstPage[1] + ' 页 · '), mode + ' second page');
        if (mode === 'scroll') {
            await page.locator('#sheet').evaluate(el => { el.scrollTop = el.scrollHeight; });
            await page.waitForFunction(total => document.querySelector('#progress').textContent === total + '/' + total + ' 页 · 50%', firstPage[1]);
        }
        const before = await page.locator('#stage').boundingBox();
        await page.mouse.click(160, 360);
        await page.locator('#next').waitFor({state: 'visible'});
        const after = await page.locator('#stage').boundingBox();
        check(before.height === after.height, mode + ' toolbar reflow');
        const bar = await page.locator('#reader-controls').evaluate(el => getComputedStyle(el).backgroundColor);
        const paper = await page.locator('#sheet').evaluate(el => getComputedStyle(el).backgroundColor);
        check(bar !== paper && bar.startsWith('rgb('), mode + ' toolbar color');
        check(await page.locator('.sheet').evaluateAll(nodes =>
            nodes.every(el => getComputedStyle(el).backgroundImage === 'none')), mode + ' plain paper with legacy settings');
        if (mode === 'slide') {
            await page.evaluate(() => reader.openSettings());
            await page.locator('#toolbar').click();
            const wheel = await page.locator('#color-wheel').boundingBox();
            await page.mouse.move(wheel.x + wheel.width / 2, wheel.y + wheel.height / 2);
            await page.mouse.down();
            await page.mouse.move(wheel.x + wheel.width * .8, wheel.y + wheel.height * .35, {steps: 5});
            await page.mouse.up();
            const saved = await page.evaluate(() => JSON.parse(nativeState));
            check(saved.light.toolbar !== '#e9dfd2' && saved.light.background === '#e7dfcf', 'save toolbar independently');
            check(saved.dark.toolbar === '#303744', 'preserve night toolbar');
            await page.locator('#detail-done').click();
            await page.locator('#done').click();
            check(await page.locator('#reader-controls').evaluate(el => getComputedStyle(el).backgroundColor) !== bar, 'apply wheel color');
        }
        check(await page.getByRole('button', {name: '上一章'}).isDisabled(), mode + ' first chapter');
        await page.getByRole('button', {name: '下一章'}).click();
        await page.waitForFunction(() => window.requestsForTest.some(r => r.direction === 1));
        await page.evaluate(() => {
            const request = window.requestsForTest.find(r => r.direction === 1).request;
            reader.setAdjacent({request, document: {id: 'two', title: '第二章', index: 1, total: 2,
                previous: true, next: false, text: '最后一章。'}});
        });
        await page.waitForFunction(() => document.querySelector('#progress').textContent === '1/1 页 · 100%');
        check(await progress.getAttribute('aria-valuenow') === '100' && await page.locator('#next').isDisabled(), mode + ' last chapter');
        await page.getByRole('button', {name: '上一章'}).click();
        if (mode !== 'scroll') {
            await page.waitForFunction(() => window.requestsForTest.some(r => r.direction === -1));
            await page.evaluate(() => {
                const request = window.requestsForTest.find(r => r.direction === -1).request;
                reader.setAdjacent({request, document: {id: 'one', title: '第一章', index: 0, total: 2,
                    previous: false, next: true, text: '较长的第一章正文。'.repeat(900)}});
            });
        }
        await page.waitForFunction(() => document.querySelector('#previous').disabled);
        check((await progress.innerText()).startsWith('1/') && await page.evaluate(() => window.positionForTest.page === 1 && window.positionForTest.chapter === 'one'), mode + ' previous chapter start');
        await page.mouse.click(160, 360);
        check(await progress.isVisible() && !await page.locator('#next').isVisible(), mode + ' dismissed toolbar');
    }
    return 'Passed slide, cover, curl and scroll navigation, progress and overlay checks';
}
