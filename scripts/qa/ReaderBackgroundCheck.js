async page => {
    const check = (ok, message) => { if (!ok) throw Error(message); };
    const luminance = rgb => {
        const [r, g, b] = rgb.match(/\d+/g).map(channel => {
            const v = Number(channel) / 255;
            return v <= .04045 ? v / 12.92 : ((v + .055) / 1.055) ** 2.4;
        });
        return .2126 * r + .7152 * g + .0722 * b;
    };
    const light = {paper:'custom', background:'#dfd8cf', ink:'#322e28', image:'river'};
    const dark = {paper:'night', background:'#292a2c', ink:'#ded5c5', image:'lotus'};
    await page.goto('http://127.0.0.1:18093/index.html');
    await page.evaluate(({light, dark}) => {
        window.ReaderNative = {event(raw) {
            const event = JSON.parse(raw);
            if (event.type === 'save') window.savedSettings = event.settings;
        }};
        reader.setEnvironment({dark:false, settings:{light, dark}});
        reader.setChapter({id:'paper', title:'第一章', text:'一段正文。', index:0, total:1});
    }, {light, dark});
    await page.waitForFunction(() => !document.documentElement.hasAttribute('data-starting'));
    const surface = () => page.locator('#sheet').evaluate(el => {
        const css = getComputedStyle(el);
        return {background:css.backgroundColor, ink:css.color, image:css.backgroundImage};
    });
    const original = await surface();
    check(original.background === 'rgb(223, 216, 207)' && original.ink === 'rgb(50, 46, 40)' && original.image === 'none',
        'Restore custom colors from illustrated paper');
    await page.evaluate(() => reader.openSettings());
    check(await page.getByText('背景图片', {exact:true}).count() === 0, 'Image settings still present');
    for (const name of ['麦纸','浅杏','雾灰','夜墨']) {
        const preset = page.getByRole('button', {name, exact:true});
        await preset.click();
        check(await preset.getAttribute('aria-pressed') === 'true', 'Select ' + name);
        const {background, ink, image} = await surface();
        const bg = luminance(background), fg = luminance(ink);
        check(image === 'none' && (Math.max(bg,fg) + .05) / (Math.min(bg,fg) + .05) >= 7, 'Paper contrast for ' + name);
    }
    const saved = await page.evaluate(() => window.savedSettings);
    check(!('image' in saved.light) && !('image' in saved.dark), 'Omit obsolete image preferences on save');
    check(saved.dark.background === dark.background && saved.dark.ink === dark.ink, 'Preserve night colors');
    return 'Passed legacy settings, solid paper, and preset contrast checks';
}
