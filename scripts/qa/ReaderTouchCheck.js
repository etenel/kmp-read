async page => {
    await page.goto('http://127.0.0.1:18093/index.html');
    await page.evaluate(() => {
        reader.setEnvironment({scale: 1, settings: {mode: 'cover'}});
        reader.setChapter({id: 'touch', title: '触摸测试', text: '用于验证点击和翻页的正文。\n'.repeat(160),
            index: 0, total: 1, anchor: 0});
    });
    await page.waitForFunction(() => !document.documentElement.hasAttribute('data-starting'));
    const client = await page.context().newCDPSession(page);
    const stage = await page.locator('#stage').boundingBox();
    const contact = (id, x, y) => ({id, x: stage.x + stage.width * x, y: stage.y + stage.height * y});
    const center = contact(2, .5, .5);
    const right = contact(2, .85, .5);
    const left = contact(2, .15, .5);
    const footer = await page.locator('#reader-footer').boundingBox();
    const stale = {id: 1, x: footer.x + 2, y: footer.y + footer.height / 2};
    const touch = (type, touchPoints) => client.send('Input.dispatchTouchEvent', {type, touchPoints});
    const toolbar = page.locator('#reader-controls');
    const progress = page.locator('#progress');
    const first = await progress.textContent();
    try {
        // Keep a contact outside the reading surface so the new finger is non-primary.
        await touch('touchStart', [stale]);
        await touch('touchStart', [stale, center]);
        await touch('touchEnd', []);
        await toolbar.waitFor({state: 'visible', timeout: 3000});
        await touch('touchStart', [center]);
        await touch('touchEnd', []);
        await toolbar.waitFor({state: 'hidden'});

        await touch('touchStart', [stale]);
        await touch('touchStart', [stale, right]);
        // Only the second finger moves. It stays non-primary after the first lifts.
        await touch('touchEnd', [stale]);
        await touch('touchMove', [left]);
        await touch('touchEnd', []);
        await page.waitForFunction(() => document.querySelector('#progress').textContent.startsWith('2/'), null, {timeout: 3000});

        const second = contact(3, .65, .45);
        const interrupts = {
            secondFinger: () => touch('touchStart', [center, second]),
            cancel: () => touch('touchCancel', []),
            blur: () => page.evaluate(() => window.dispatchEvent(new Event('blur'))),
            captureLoss: () => page.evaluate(() => stage.releasePointerCapture(dragging.id)),
        };
        for (const [name, interrupt] of Object.entries(interrupts)) {
            await touch('touchStart', [left]);
            await touch('touchMove', [center]);
            if (!await page.locator('#other').isVisible()) throw Error(name + ' did not start a drag');
            await interrupt();
            if (name === 'captureLoss') await touch('touchMove', [right]);
            if (name !== 'cancel') await touch('touchEnd', []);
            if (!(await progress.textContent()).startsWith('2/') || await toolbar.isVisible() ||
                await page.locator('#other').isVisible()) throw Error(name + ' did not discard the turn');
        }

        await touch('touchStart', [left]);
        await touch('touchEnd', []);
        await page.waitForFunction(first => document.querySelector('#progress').textContent === first, first, {timeout: 3000});
    } finally {
        await client.detach();
    }
    return 'Passed non-primary tap and swipe, multi-touch, cancel, blur, capture loss, and single-finger recovery';
}
