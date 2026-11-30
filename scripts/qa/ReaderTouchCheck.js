async page => {
    await page.goto('http://127.0.0.1:18093/index.html');
    await page.evaluate(() => {
        window.touchCheck = {active: null, events: []};
        for (const type of ['pointerdown', 'pointerup', 'pointercancel']) {
            document.addEventListener(type, e => {
                window.touchCheck.events.push({type, id: e.pointerId, primary: e.isPrimary});
                if (type === 'pointerdown' && document.querySelector('#stage').contains(e.target)) window.touchCheck.active = e.pointerId;
            });
        }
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
    const secondPage = first.split(' · ')[0].replace(/^1\//, '2/');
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
        await page.waitForFunction(expected => document.querySelector('#progress').textContent.split(' · ')[0] === expected, secondPage, {timeout: 3000});

        const secondProgress = await progress.textContent();
        const second = contact(3, .65, .45);
        const interrupts = {
            secondFinger: () => touch('touchStart', [center, second]),
            cancel: () => touch('touchCancel', []),
            blur: () => page.evaluate(() => window.dispatchEvent(new Event('blur'))),
            captureLoss: () => page.evaluate(() => document.querySelector('#stage').releasePointerCapture(window.touchCheck.active)),
        };
        for (const [name, interrupt] of Object.entries(interrupts)) {
            await touch('touchStart', [left]);
            await touch('touchMove', [center]);
            if (!await page.locator('#other').isVisible()) throw Error(name + ' did not start a drag');
            await interrupt();
            if (name === 'captureLoss') await touch('touchMove', [right]);
            // touchCancel terminates all contacts; an extra touchEnd would describe no active gesture.
            if (name !== 'cancel') await touch('touchEnd', []);
            if ((await progress.textContent()) !== secondProgress || await toolbar.isVisible() ||
                await page.locator('#other').isVisible()) throw Error(name + ' did not discard the turn');
        }

        const cancelled = await page.evaluate(() => window.touchCheck.events.filter(e => e.type === 'pointercancel'));
        if (!cancelled.length) throw Error('CDP touchCancel did not terminate the contact');
        const bottom = {id: 2, x: right.x, y: stage.y + stage.height - 2};
        const outside = {...bottom, y: bottom.y + 5};
        await touch('touchStart', [bottom]);
        await touch('touchMove', [outside]);
        await touch('touchEnd', []);
        if (await page.locator('#other').isVisible() || await toolbar.isVisible()) throw Error('Outside touch release became a tap');

        // Mouse pointers do not have the implicit capture that normal touch pointers receive.
        await page.mouse.move(bottom.x, bottom.y);
        await page.mouse.down();
        await page.mouse.move(outside.x, outside.y);
        await page.mouse.up();
        await page.mouse.move(center.x, bottom.y);
        if (await page.locator('#other').isVisible()) throw Error('Outside mouse release left a stale drag');
        await touch('touchStart', [center]);
        await page.waitForTimeout(450);
        await touch('touchEnd', []);
        if (await toolbar.isVisible() || (await progress.textContent()) !== secondProgress) throw Error('Long press became a tap');

        // The native long-press selection is separate from the reader's tap handling.
        await page.evaluate(() => window.getSelection()?.removeAllRanges());
        await touch('touchStart', [left]);
        await touch('touchEnd', []);
        await page.waitForFunction(first => document.querySelector('#progress').textContent === first, first, {timeout: 3000});
    } finally {
        await touch('touchCancel', []).catch(() => {});
        await client.detach();
    }
    return 'Passed non-primary tap and swipe, multi-touch, cancel, blur, capture loss, outside releases, long press, and single-finger recovery';
}
