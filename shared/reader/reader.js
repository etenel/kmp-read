'use strict';

const byId = id => document.getElementById(id);
const stage = byId('stage'), sheet = byId('sheet'), other = byId('other'), fold = byId('fold');
const flow = sheet.firstElementChild, spare = other.firstElementChild;
const continuous = byId('continuous');
const back = document.createElement('article');
back.className = 'flow manuscript';
fold.className = 'sheet';
fold.append(back);
const spoken = document.createElement('article');
spoken.className = 'sr-only';
stage.append(spoken);
const dialog = byId('settings'), detail = byId('setting-detail');
const choices = {
    mode: {slide:'滑动', cover:'覆盖', curl:'仿真', scroll:'滚动'},
    family: {sans:'黑体', serif:'衬线', mono:'等宽'},
    script: {original:'原文', cn:'简体中文', tw:'繁體中文'},
    appearance: {auto:'跟随应用', light:'浅色', dark:'深色'},
};
const papers = {
    oat:   {name:'麦纸', background:'#e7dfcf', ink:'#34312d'},
    peach: {name:'浅杏', background:'#ecd5c4', ink:'#3c302a'},
    mist:  {name:'雾灰', background:'#d9dad5', ink:'#303532'},
    night: {name:'夜墨', background:'#292a2c', ink:'#ded5c5'},
};
const swatches = [
    ['墨黑','#242422'], ['深灰','#454c54'], ['石灰','#7c8794'], ['月白','#d9d7cf'], ['旧米白','#faf6ec'], ['纯白','#ffffff'],
    ['深褐','#50372d'], ['陶红','#b05045'], ['暖橘','#ec956d'], ['浅杏','#f3d9c7'], ['奶黄','#f4e4b0'], ['绯粉','#efd9e2'],
    ['墨绿','#263a30'], ['松绿','#54826e'], ['豆绿','#deebd9'], ['雾蓝','#e3e8ec'], ['海青','#347d95'], ['靛蓝','#34507d'],
    ['夜灰','#202322'], ['深蓝','#252e3e'], ['藤紫','#775f94'], ['丁香','#dcd1ee'], ['茶褐','#88674c'], ['沙金','#d2b981'],
];
const quickColors = {
    ink: [['纸墨',papers.oat.ink], ['暖褐','#806b58'], ['灰褐','#a79d8d'], ['暖米白',papers.night.ink]],
    toolbar: [['燕麦','#e9dfd2'], ['雾蓝','#cbd9e3'], ['灰紫','#d9d1df'], ['夜岩','#303744']],
};
const colorSliders = ['color-hue','color-saturation','color-lightness'].map(byId);
function paperColors(id) {
    const {background, ink} = papers[id];
    return {paper:id, background, ink};
}
const defaults = {mode:'slide', family:'serif', size:18, leading:1.8, spacing:16, bold:false, script:'original', appearance:'auto',
    light:{...paperColors('oat'), toolbar:'#e9dfd2'},
    dark:{...paperColors('night'), toolbar:'#303744'}};
const fonts = {sans:'system-ui, sans-serif', serif:'var(--heading-font)', mono:'ui-monospace, monospace'};
const chapterNumber = /^(第\s*[〇零一二三四五六七八九十百千万两兩0-9]+\s*[章节回卷][\s：:、·—.－-]*)(?=\S)/;
let config = {...defaults}, chapter, darkApp = false, scale = 1;
let anchor = 0, page = 0, count = 1, length = 0, entries = [], boundaries = new Map();
let dragging = null, animation = 0, reflowFrame = 0, scrollFrame = 0, converters = {};
let nativeState = '', pendingTheme = null;
let controlsVisible = false, activeSetting = '';
const sections = new Map(), requests = new Map(), failed = new Map();
const pagedNeighbors = new Map();
let pendingBoundary = null, turningChapter = null;
let nextRequest = 0;
let environmentReady = false, firstFrameReady = false, preparingFirstFrame = false;
const readerFontsReady = document.fonts
    ? document.fonts.load('18px "Reader Song"').catch(() => []).then(() => document.fonts.ready)
    : Promise.resolve();
const clamp = (n,min,max) => Math.max(min, Math.min(max, n));
const dark = () => config.appearance === 'auto' ? darkApp : config.appearance === 'dark';
const scrolling = () => config.mode === 'scroll';
function emit(type, data = {}) {
    const event = {type, chapter:chapter?.id, ...data};
    if (window.webkit?.messageHandlers?.reader) window.webkit.messageHandlers.reader.postMessage(event);
    else if (window.ReaderNative) window.ReaderNative.event(JSON.stringify(event));
}
function settings(value) {
    const parsed = value || {};
    const light = {...defaults.light,...parsed.light}, dark = {...defaults.dark,...parsed.dark};
    delete light.image;
    delete dark.image;
    return {...defaults,...parsed,light,dark};
}
function modalOpen() { return dialog.open || detail.open; }
function colors() { return config[dark() ? 'dark' : 'light']; }
function drawPalette() {
    const {background, ink, toolbar, paper} = colors();
    const channels = [1, 3, 5].map(start => parseInt(toolbar.slice(start, start + 2), 16) / 255)
        .map(v => v <= .04045 ? v / 12.92 : ((v + .055) / 1.055) ** 2.4);
    const luminance = channels[0] * .2126 + channels[1] * .7152 + channels[2] * .0722;
    document.documentElement.style.setProperty('--chrome', toolbar);
    document.documentElement.style.setProperty('--chrome-ink', luminance > .179 ? '#000' : '#fff');
    document.documentElement.style.setProperty('--paper', background);
    document.documentElement.style.setProperty('--ink', ink);
    const preset = papers[paper];
    const matches = preset?.background === background.toLowerCase() && preset.ink === ink.toLowerCase();
    markSelected(byId('quick-background'), 'paper', matches ? paper : 'custom');
    byId('background').title = background.toUpperCase();
    for (const [key,value] of Object.entries({ink,toolbar})) {
        byId(key).title = value.toUpperCase();
        markSelected(byId('quick-' + key), 'color', value.toLowerCase());
    }
    if (activeSetting === 'background' || activeSetting in quickColors) {
        const current = colors()[activeSetting].toLowerCase();
        byId('selected-color').textContent = current.toUpperCase();
        markSelected(byId('swatches'), 'color', current);
    }
}
function drawStyle() {
    const style = document.documentElement.style;
    drawPalette();
    style.setProperty('--font', fonts[config.family]);
    style.setProperty('--size', (config.size * scale) + 'px');
    style.setProperty('--leading', config.leading);
    style.setProperty('--spacing', config.spacing + 'px');
    style.setProperty('--weight', config.bold ? '700' : '400');
    style.colorScheme = dark() ? 'dark' : 'light';
    document.documentElement.toggleAttribute('data-dark', dark());
    stage.classList.toggle('scrolling', scrolling());
    flow.setAttribute('aria-hidden', String(!scrolling()));
    spoken.hidden = scrolling();
    if (pendingTheme !== dark()) {
        pendingTheme = dark();
        emit('theme', {dark: dark(), appearance: config.appearance});
    }
}
function setFields() {
    for (const [name, options] of Object.entries(choices)) {
        if (name !== 'mode') byId(name).textContent = options[config[name]] || '';
    }
    byId('bold').checked = config.bold;
    for (const name of ['leading','spacing']) byId(name).value = config[name];
    byId('sizeValue').textContent = config.size;
    byId('size-smaller').disabled = config.size <= 12;
    byId('size-larger').disabled = config.size >= 40;
    byId('leadingValue').textContent = config.leading.toFixed(1) + ' 倍';
    byId('spacingValue').textContent = config.spacing;
    markSelected(byId('mode'), 'mode', config.mode);
    const presets = [...byId('leading-presets').children].map(button => button.dataset.leading);
    const leading = presets.reduce((closest, value) =>
        Math.abs(value - config.leading) < Math.abs(closest - config.leading) ? value : closest);
    markSelected(byId('leading-presets'), 'leading', leading);
}
function markSelected(group, key, value) {
    for (const button of group.children) button.setAttribute('aria-pressed', String(button.dataset[key] === value));
}
function convert(text) {
    if (config.script === 'original') return text;
    const target = config.script;
    if (!converters[target]) converters[target] = OpenCC.Converter({from: target === 'tw' ? 'cn' : 'tw', to:target});
    return converters[target](text);
}
function writeText(article, data) {
    const paragraphs = [data.title,...data.text.replace(/\r\n?/g,'\n').split('\n')];
    const entries = [];
    let length = 0;
    const fragment = document.createDocumentFragment();
    function appendText(element, original, heading) {
        const node = document.createTextNode(convert(original));
        element.append(node);
        entries.push({node, start:length, size:original.length, heading});
        length += original.length;
    }
    paragraphs.forEach((raw, i) => {
        const block = document.createElement(i === 0 ? 'h1' : 'p');
        // Use text nodes so markup in a downloaded book remains readable text.
        const original = raw || '\u00a0';
        const prefix = i === 0 ? original.match(chapterNumber)?.[1] : null;
        if (prefix) {
            const overline = document.createElement('span');
            overline.className = 'chapter-number';
            block.append(overline);
            appendText(overline, prefix, true);
            appendText(block, original.slice(prefix.length), true);
        } else appendText(block, original, i === 0);
        if (i > 0 && raw && !/^\s/.test(raw)) block.className = 'indent';
        fragment.append(block);
    });
    article.replaceChildren(fragment);
    return {entries,length,node:article};
}
function buildText() {
    ({entries, length} = writeText(flow, chapter));
    spare.replaceChildren();
    back.replaceChildren();
}
function entryAt(offset, entries) {
    let lo = 0, hi = entries.length - 1;
    while (lo < hi) {
        const mid = (lo + hi + 1) >> 1;
        if (entries[mid].start <= offset) lo = mid;
        else hi = mid - 1;
    }
    return entries[lo];
}
function charPosition(offset, part = {entries,length,node:flow}) {
    const entry = entryAt(clamp(offset, 0, part.length - 1), part.entries);
    if (!entry) return {x:0,y:0};
    const local = clamp(Math.floor((offset - entry.start) * entry.node.length / entry.size), 0, entry.node.length - 1);
    const range = document.createRange();
    range.setStart(entry.node,local);
    range.setEnd(entry.node,local + 1);
    const rect = range.getBoundingClientRect(), box = part.node.getBoundingClientRect();
    return {x:rect.left - box.left, y:rect.top - box.top};
}
function firstOffset(test, part) {
    let lo = 0, hi = part?.length ?? length;
    while (lo < hi) {
        const middle = Math.floor((lo + hi) / 2);
        if (test(charPosition(middle, part))) hi = middle;
        else lo = middle + 1;
    }
    return lo;
}
function pageStart(index) {
    if (index <= 0) return 0;
    if (index >= count) return length;
    if (!boundaries.has(index)) boundaries.set(index, firstOffset(pos => pos.x >= index * stage.clientWidth - 1));
    return boundaries.get(index);
}
function accessiblePage() {
    if (scrolling() || !entries.length) return;
    const from = pageStart(page), until = pageStart(page + 1);
    const fragment = document.createDocumentFragment();
    for (let i = entries.indexOf(entryAt(from, entries)); i < entries.length; i++) {
        const e = entries[i];
        if (e.start >= until) break;
        const existingHeading = e.heading && fragment.lastElementChild?.tagName === 'H1';
        const block = existingHeading ? fragment.lastElementChild : document.createElement(e.heading ? 'h1' : 'p');
        const start = Math.max(0,Math.floor((from-e.start)*e.node.length/e.size));
        const end = Math.min(e.node.length,Math.ceil((until-e.start)*e.node.length/e.size));
        block.append(e.node.data.slice(start,end));
        if (!existingHeading) fragment.append(block);
    }
    spoken.replaceChildren(fragment);
}
function report() {
    if (!chapter) return;
    byId('previous').disabled = !chapter.previous;
    byId('next').disabled = !chapter.next;
    let currentPage = page + 1, totalPages = count;
    let chapterFraction = currentPage / totalPages;
    if (scrolling()) {
        const node = sections.get(chapter.index)?.node;
        const chapterHeight = node?.offsetHeight, viewportHeight = sheet.clientHeight;
        if (chapterHeight && viewportHeight) {
            const offset = Math.max(0, sheet.scrollTop - topOf(node));
            const visibleEnd = offset + viewportHeight;
            const atEnd = visibleEnd >= chapterHeight - 1;
            totalPages = Math.max(1, Math.ceil(chapterHeight / viewportHeight));
            currentPage = atEnd && offset > 0 ? totalPages : Math.floor(offset / viewportHeight) + 1;
            chapterFraction = atEnd ? 1 : clamp(visibleEnd / chapterHeight, 0, 1);
        } else chapterFraction = 0;
    }
    const percent = Math.floor(10000 * (chapter.index + chapterFraction) / chapter.total) / 100;
    const progress = byId('progress');
    const summary = currentPage + '/' + totalPages + ' 页 · ' + percent + '%';
    if (progress.textContent !== summary) {
        progress.textContent = summary;
        progress.setAttribute('aria-valuenow', String(percent));
        progress.setAttribute('aria-valuetext', '本章第 ' + currentPage + ' 页，共 ' + totalPages + ' 页，全书 ' + percent + '%');
    }
    emit('position', {anchor, page:currentPage, count:totalPages});
    if (!scrolling()) {
        if (page <= 1) prepareBoundary(-1);
        if (page >= count - 2) prepareBoundary(1);
    }
}
function pageCount(article) {
    return Math.max(1, Math.ceil(article.scrollWidth / stage.clientWidth));
}
function shift(article,index) { article.style.transform = 'translateX(' + (-index * stage.clientWidth) + 'px)'; }
function cleanTurn() {
    cancelAnimationFrame(animation); animation = 0; dragging = null;
    if (turningChapter) {
        spare.replaceChildren(); back.replaceChildren();
        turningChapter = null;
    }
    for (const el of [sheet,other,fold]) {
        el.style.transform = ''; el.style.clipPath = ''; el.style.zIndex = ''; el.style.boxShadow = '';
    }
    other.style.display = 'none'; fold.style.display = 'none';
    if (!scrolling()) shift(flow,page);
}
function addSection(data) {
    const node = document.createElement('article');
    node.className = 'manuscript';
    const part = {...writeText(node, data), data};
    sections.set(data.index, part);
    return part;
}
function resetScroll() {
    sections.clear(); requests.clear(); failed.clear();
    continuous.replaceChildren(addSection(chapter).node);
}
function topOf(node) {
    return node.getBoundingClientRect().top - sheet.getBoundingClientRect().top + sheet.scrollTop;
}
function withScrollHeld(change) {
    const current = sections.get(chapter.index)?.node;
    const y = current?.getBoundingClientRect().top;
    change();
    if (current && y !== undefined) sheet.scrollTop += current.getBoundingClientRect().top - y;
}
function loadAdjacent(direction, go = false) {
    const index = chapter.index + direction;
    const part = sections.get(index);
    if (part) {
        if (go) sheet.scrollTop = topOf(part.node);
        return;
    }
    if (index < 0 || index >= chapter.total) return;
    const pending = requests.get(index);
    if (pending) { pending.go ||= go; return; }
    const retry = failed.get(index);
    if (retry) {
        if (!go) return;
        withScrollHeld(() => retry.remove());
        failed.delete(index);
    }
    const request = ++nextRequest;
    requests.set(index, {request, go});
    emit('prepare', {direction, request});
}
function showAdjacent({request, document: data, error}) {
    if (!chapter) return;
    if (!scrolling()) {
        const entry = [...pagedNeighbors.values()].find(candidate => candidate.request === request);
        if (!entry) return;
        if (data?.index === chapter.index + entry.direction) entry.data = data;
        else entry.failed = true;
        if (pendingBoundary?.direction === entry.direction) {
            turn(entry.direction, pendingBoundary.skipToChapter);
        }
        return;
    }
    const pending = [...requests].find(([, value]) => value.request === request);
    if (!pending) return;
    const [index, entry] = pending;
    requests.delete(index);
    if (Math.abs(index - chapter.index) !== 1) return;
    if (data?.index === index) {
        const part = addSection(data);
        withScrollHeld(() => index < chapter.index ? continuous.prepend(part.node) : continuous.append(part.node));
        if (entry.go) sheet.scrollTop = topOf(part.node);
    } else {
        const retry = document.createElement('button');
        retry.textContent = (error || '章节加载失败') + ' · 重试';
        retry.onclick = () => loadAdjacent(index - chapter.index, true);
        failed.set(index, retry);
        withScrollHeld(() => index < chapter.index ? continuous.prepend(retry) : continuous.append(retry));
    }
}
function requestNearEdges() {
    const part = sections.get(chapter.index);
    if (!part) return;
    const top = topOf(part.node);
    if (sheet.scrollTop - top <= sheet.clientHeight * .65) loadAdjacent(-1);
    if (top + part.node.offsetHeight - sheet.scrollTop <= sheet.clientHeight * 1.65) loadAdjacent(1);
}
function updateScrollPosition() {
    if (!chapter || !scrolling()) return;
    const probe = sheet.scrollTop + 1;
    let visible;
    for (const part of sections.values()) {
        if ((!visible || part.data.index > visible.data.index) && topOf(part.node) <= probe) visible = part;
    }
    if (!visible) return;
    if (visible.data.id !== chapter.id) {
        emit('visible', {to: visible.data.id});
        chapter = visible.data;
        withScrollHeld(() => {
            for (const index of new Set([...sections.keys(), ...requests.keys(), ...failed.keys()])) {
                if (Math.abs(index - chapter.index) <= 1) continue;
                sections.get(index)?.node.remove(); sections.delete(index);
                failed.get(index)?.remove(); failed.delete(index);
                requests.delete(index);
            }
        });
    }
    const y = sheet.scrollTop - topOf(visible.node);
    anchor = y <= 1 ? 0 : clamp(firstOffset(p => p.y >= y, visible), 0, visible.length - 1);
    report();
    requestNearEdges();
}
function layout() {
    reflowFrame = 0;
    if (!chapter || !stage.clientWidth || !stage.clientHeight) return;
    cleanTurn(); boundaries.clear();
    if (scrolling()) {
        const part = sections.get(chapter.index);
        if (!part) return;
        continuous.style.setProperty('--viewport-height', sheet.clientHeight + 'px');
        count = 1; page = 0;
        anchor = clamp(anchor, 0, part.length - 1);
        sheet.scrollTop = topOf(part.node) + (anchor === 0 ? 0 : charPosition(anchor,part).y);
        requestNearEdges();
    } else {
        const wanted = anchor < 0 ? length - 1 : clamp(anchor,0,Math.max(0,length-1));
        sheet.scrollTop = 0;
        count = pageCount(flow);
        page = clamp(Math.floor((charPosition(wanted).x + 1)/stage.clientWidth),0,count - 1);
        shift(flow,page);
        anchor = wanted;
    }
    accessiblePage(); report();
}
function scheduleLayout() {
    if (!environmentReady || !chapter) return;
    if (!firstFrameReady) {
        if (preparingFirstFrame) return;
        preparingFirstFrame = true;
        readerFontsReady.then(() => {
            reflowFrame = requestAnimationFrame(() => {
                layout();
                firstFrameReady = true;
                document.documentElement.removeAttribute('data-starting');
                emit('painted');
            });
        });
        return;
    }
    cancelAnimationFrame(reflowFrame);
    reflowFrame = requestAnimationFrame(layout);
}
window.reader = {
    setChapter(value) {
        const changed = !chapter || chapter.id !== value.id || chapter.text !== value.text || chapter.title !== value.title;
        chapter = value;
        if (changed) {
            pagedNeighbors.clear(); pendingBoundary = null;
            anchor = value.anchor ?? 0;
            if (scrolling()) resetScroll(); else buildText();
        }
        if (changed) { drawStyle(); scheduleLayout(); }
        else report();
    },
    setEnvironment(value) {
        environmentReady = true;
        const wasScrolling = scrolling();
        const previousScript = config.script;
        const data = JSON.stringify(value.settings || {});
        if (nativeState !== data) {
            nativeState = data;
            config = settings(value.settings);
        }
        darkApp = value.dark;
        scale = clamp(value.scale || 1, .5, 3);
        refreshText(wasScrolling, previousScript);
        drawStyle(); setFields(); scheduleLayout();
    },
    setAdjacent: showAdjacent,
    setControls,
    openSettings() {
        if (modalOpen()) return;
        setFields(); dialog.showModal(); emit('settings',{open:true});
    },
    closeSettings() { if (detail.open) detail.close(); else if (dialog.open) dialog.close(); },
    turn(direction) { turn(direction); }
};
function refreshText(wasScrolling, previousScript) {
    if (!chapter) return;
    if (wasScrolling !== scrolling()) { pagedNeighbors.clear(); pendingBoundary = null; }
    if (scrolling()) {
        if (!wasScrolling || !sections.size) resetScroll();
        else if (previousScript !== config.script) {
            for (const part of sections.values()) Object.assign(part, writeText(part.node, part.data));
        }
    } else if (wasScrolling || previousScript !== config.script) {
        sections.clear(); requests.clear(); failed.clear(); continuous.replaceChildren();
        buildText();
    }
}
function saveSettings() {
    nativeState = JSON.stringify(config);
    emit('save',{settings:config});
}
function updateSetting(id, value) {
    const wasScrolling = scrolling(), previousScript = config.script;
    if (['size','leading','spacing'].includes(id)) config[id] = Number(value);
    else config[id] = value;
    refreshText(wasScrolling, previousScript);
    drawStyle(); setFields(); scheduleLayout();
    saveSettings();
}
function hexToHsl(hex) {
    const [r, g, b] = hex.slice(1).match(/../g).map(channel => parseInt(channel,16) / 255);
    const max = Math.max(r,g,b), min = Math.min(r,g,b), delta = max - min, light = (max + min) / 2;
    if (delta === 0) return [0,0,Math.round(light * 100)];
    const hue = max === r ? (g - b) / delta : max === g ? (b - r) / delta + 2 : (r - g) / delta + 4;
    return [Math.round((hue * 60 + 360) % 360) % 360,
        Math.round(delta / (1 - Math.abs(2 * light - 1)) * 100), Math.round(light * 100)];
}
function hslToHex(hue, saturation, lightness) {
    const light = lightness / 100, amplitude = saturation / 100 * Math.min(light, 1 - light);
    const channels = [0,8,4].map(n => {
        const k = (n + hue / 30) % 12;
        const channel = light - amplitude * Math.max(-1, Math.min(k - 3, 9 - k, 1));
        return Math.round(channel * 255).toString(16).padStart(2,'0');
    });
    return '#' + channels.join('');
}
function setColor(key, value) {
    colors()[key] = value;
    if (key === 'toolbar') emit('toolbarPreview', {color:value});
    else colors().paper = 'custom';
    drawPalette();
}
function colorButton(name, color, select) {
    const button = document.createElement('button');
    button.type = 'button'; button.dataset.color = color;
    button.setAttribute('aria-label', name + ' ' + color.toUpperCase());
    button.style.setProperty('--swatch', color);
    button.onclick = select;
    return button;
}
function syncColorSliders(color) {
    hexToHsl(color).forEach((part,i) => { colorSliders[i].value = part; });
    drawWheel();
}
const wheel = byId('color-wheel');
function drawWheel() {
    const [h,s,l] = colorSliders.map(field => field.valueAsNumber);
    const angle = h * Math.PI / 180;
    const cursor = wheel.firstElementChild;
    cursor.style.left = (50 + Math.cos(angle) * s / 2) + '%';
    cursor.style.top = (50 + Math.sin(angle) * s / 2) + '%';
    cursor.style.backgroundColor = colors()[activeSetting];
    wheel.style.setProperty('--wheel-shade', l < 50 ? 'rgba(0,0,0,' + (1-l/50) + ')' : 'rgba(255,255,255,' + (l/50-1) + ')');
}
function applySliders() {
    setColor(activeSetting, hslToHex(...colorSliders.map(field => field.valueAsNumber)));
    drawWheel();
}
function pickWheel(event) {
    const rect = wheel.getBoundingClientRect();
    const x = (event.clientX - rect.left) / rect.width * 2 - 1;
    const y = (event.clientY - rect.top) / rect.height * 2 - 1;
    const radius = Math.hypot(x, y);
    if (radius > .01) colorSliders[0].value = Math.round((Math.atan2(y, x) * 180 / Math.PI + 360) % 360) % 360;
    colorSliders[1].value = Math.round(Math.min(1, radius) * 100);
    applySliders();
}
wheel.onpointerdown = event => {
    if (!event.isPrimary || event.button !== 0) return;
    wheel.setPointerCapture(event.pointerId);
    pickWheel(event);
};
wheel.onpointermove = event => { if (wheel.hasPointerCapture(event.pointerId)) pickWheel(event); };
wheel.onlostpointercapture = saveSettings;
for (const [id, {name, background, ink}] of Object.entries(papers)) {
    const button = document.createElement('button');
    button.type = 'button'; button.dataset.paper = id; button.textContent = name;
    button.style.backgroundColor = background; button.style.color = ink;
    button.onclick = () => {
        Object.assign(colors(), paperColors(id));
        drawPalette(); saveSettings();
    };
    byId('quick-background').append(button);
}
const paperSwatches = Object.values(papers).map(({name, background}) => [name, background]);
for (const [name, color] of [...quickColors.ink, ...paperSwatches, ...swatches]) {
    byId('swatches').append(colorButton(name, color, () => {
        setColor(activeSetting, color);
        syncColorSliders(color);
        saveSettings();
    }));
}
for (const [key, presets] of Object.entries(quickColors)) {
    for (const [name, color] of presets) {
        byId('quick-' + key).append(colorButton(name, color, () => {
            setColor(key, color);
            saveSettings();
        }));
    }
}
for (const slider of colorSliders) {
    slider.oninput = applySliders;
    slider.onchange = saveSettings;
}
byId('size-smaller').onclick = () => updateSetting('size', clamp(config.size - 1, 12, 40));
byId('size-larger').onclick = () => updateSetting('size', clamp(config.size + 1, 12, 40));
for (const button of byId('leading-presets').children) {
    button.onclick = () => updateSetting('leading', button.dataset.leading);
}
for (const [mode, label] of Object.entries(choices.mode)) {
    const button = document.createElement('button');
    button.type = 'button'; button.textContent = label; button.dataset.mode = mode;
    button.onclick = () => updateSetting('mode', mode);
    byId('mode').append(button);
}
function openDetail(button) {
    const id = button.dataset.setting;
    activeSetting = id;
    const title = button.firstChild.textContent.trim();
    byId('detail-title').textContent = title;
    const list = byId('choices'), palette = byId('palette'), options = choices[id];
    list.hidden = !options; palette.hidden = Boolean(options);
    if (options) {
        const selected = config[id];
        list.replaceChildren(...Object.entries(options).map(([value, label]) => {
            const choice = document.createElement('button');
            choice.type = 'button'; choice.textContent = label;
            choice.className = 'setting-row';
            choice.setAttribute('aria-pressed', String(value === selected));
            choice.onclick = () => { updateSetting(id,value); detail.close(); };
            return choice;
        }));
    } else {
        byId('color-label').textContent = title;
        palette.dataset.key = id;
        syncColorSliders(colors()[id]);
        drawPalette();
    }
    detail.showModal();
    detail.scrollTop = 0;
}
for (const button of dialog.querySelectorAll('[data-setting]')) button.onclick = () => openDetail(button);
dialog.addEventListener('input', event => {
    const {id,value,checked} = event.target;
    if (['leading','spacing','bold'].includes(id)) updateSetting(id, id === 'bold' ? checked : value);
});
byId('done').onclick = () => dialog.close();
byId('detail-back').onclick = byId('detail-done').onclick = () => detail.close();
dialog.addEventListener('close', () => emit('settings',{open:false}));
detail.addEventListener('close', () => { if (!detail.open) activeSetting = ''; });
for (const panel of [dialog,detail]) panel.addEventListener('click', event => {
    if (event.target !== panel) return;
    const r = panel.getBoundingClientRect();
    if (event.clientX<r.left || event.clientX>r.right || event.clientY<r.top || event.clientY>r.bottom) panel.close();
});
function copyText(article) {
    if (!article.childNodes.length) article.append(...Array.from(flow.children, el => el.cloneNode(true)));
}
function polygon(points) {
    return 'polygon(' + points.map(p => p[0].toFixed(2)+'px '+p[1].toFixed(2)+'px').join(',') + ')';
}
// Intersect the page rectangle with the crease. Reflecting the lifted section
// around that line makes the back of the paper track the finger.
function cut(points, distance, keepPositive) {
    const result = [];
    for (let i=0;i<points.length;i++) {
        const a=points[i], b=points[(i+1)%points.length], da=distance(a), db=distance(b);
        if ((da >= 0) === keepPositive) result.push(a);
        if ((da<0)!==(db<0)) {
            const ratio = da/(da-db);
            result.push([a[0]+(b[0]-a[0])*ratio,a[1]+(b[1]-a[1])*ratio]);
        }
    }
    return result;
}
function renderTurn(dir,progress,corner) {
    const w=stage.clientWidth, h=stage.clientHeight;
    const t = clamp(progress, .0001, .9999);
    other.style.display = 'block';
    if (config.mode === 'slide') {
        sheet.style.transform = 'translateX('+(-dir*t*w)+'px)';
        other.style.transform = 'translateX('+(dir*(1-t)*w)+'px)';
        return;
    }
    const front = dir > 0 ? sheet : other;
    front.style.zIndex='2';
    const amount = dir > 0 ? t : 1-t;
    if (config.mode === 'cover') {
        front.style.transform = 'translateX('+(-amount*w)+'px)';
        front.style.boxShadow = '5px 0 18px #0004';
        return;
    }
    const cy = corner < h/2 ? 0 : h;
    const dx = 2*amount*w, dy = (cy === 0 ? -1 : 1)*Math.sin(Math.PI*amount)*Math.min(h*.45,w*.6);
    const hyp = Math.hypot(dx,dy), nx=dx/hyp, ny=dy/hyp;
    const d=nx*(w-dx/2)+ny*(cy-dy/2);
    const distance = ([x,y]) => nx*x + ny*y - d;
    const rect=[[0,0],[w,0],[w,h],[0,h]];
    front.style.clipPath = polygon(cut(rect,distance,false));
    const lifted = cut(rect,distance,true);
    fold.style.display='block';
    fold.style.clipPath=polygon(lifted);
    fold.style.transformOrigin='0 0';
    fold.style.transform='matrix('+[1-2*nx*nx,-2*nx*ny,-2*nx*ny,1-2*ny*ny,2*nx*d,2*ny*d].join(',')+')';
    fold.style.setProperty('--turn-shade','linear-gradient('+((Math.atan2(ny,nx)*180/Math.PI)+90)+'deg,#0002, var(--paper) 68%,#0003)');
}
function begin(dir, skipToChapter = false) {
    let target = page + dir;
    if (skipToChapter || target < 0 || target >= count) {
        const data = pagedNeighbors.get(dir)?.data;
        if (!data) return false;
        writeText(spare, data);
        target = 0;
        if (dir < 0 && !skipToChapter) {
            other.style.display = 'block';
            target = pageCount(spare) - 1;
            other.style.display = 'none';
        }
        turningChapter = {...data, anchor: dir < 0 && !skipToChapter ? -1 : 0};
    } else copyText(spare);
    shift(spare,target);
    if (config.mode === 'curl') {
        if (turningChapter && dir < 0) back.replaceChildren(...Array.from(spare.children, node => node.cloneNode(true)));
        else copyText(back);
        shift(back,dir > 0 ? page : target);
    }
    return true;
}
function prepareBoundary(dir) {
    if (!(dir < 0 ? chapter?.previous : chapter?.next) || pagedNeighbors.has(dir)) return;
    const request = ++nextRequest;
    pagedNeighbors.set(dir, {direction:dir, request});
    emit('prepare', {direction:dir, request});
}
function boundary(dir, skipToChapter = false) {
    if (!(dir < 0 ? chapter?.previous : chapter?.next)) return;
    if (pagedNeighbors.get(dir)?.failed) {
        pagedNeighbors.delete(dir);
        emit('chapter',{direction:dir, fromEnd:dir < 0 && !skipToChapter});
    } else {
        pendingBoundary = {direction:dir, skipToChapter};
        prepareBoundary(dir);
    }
}
function animate(dir,start,end,corner) {
    const started=performance.now();
    const duration = matchMedia('(prefers-reduced-motion: reduce)').matches ? 0 : 250*Math.abs(end-start);
    function tick(now) {
        const t = duration ? Math.min(1,(now-started)/duration) : 1;
        renderTurn(dir,start+(end-start)*(1-(1-t)**3),corner);
        if (t<1) animation=requestAnimationFrame(tick);
        else {
            if (end === 1 && turningChapter) {
                const data = turningChapter;
                cleanTurn();
                emit('visible', {to:data.id});
                window.reader.setChapter(data);
                cancelAnimationFrame(reflowFrame);
                layout();
                return;
            }
            if (end===1) { page+=dir; anchor=pageStart(page); }
            cleanTurn(); accessiblePage(); report();
        }
    }
    animation=requestAnimationFrame(tick);
}
function turn(dir, skipToChapter = false) {
    if (!chapter || modalOpen() || animation) return;
    pendingBoundary = null;
    if (scrolling()) { loadAdjacent(dir, true); return; }
    if (!begin(dir, skipToChapter)) { boundary(dir, skipToChapter); return; }
    animate(dir,0,1,stage.clientHeight);
}
function setControls(visible) {
    controlsVisible = visible;
    byId('reader-controls').hidden = !visible;
    const toggle = byId('controls-toggle');
    toggle.setAttribute('aria-expanded', String(visible));
    toggle.textContent = visible ? '隐藏阅读栏' : '显示阅读栏';
}
function toggleControls() {
    if (!chapter || modalOpen()) return;
    setControls(!controlsVisible);
    emit('controls', {visible:controlsVisible});
}
byId('controls-toggle').onclick = toggleControls;
byId('previous').onclick=() => turn(-1, true);
byId('next').onclick=() => turn(1, true);
function cancelDrag() {
    if (dragging) cleanTurn();
}
document.addEventListener('pointerdown', e => {
    if (!chapter || animation || modalOpen() || e.button !== 0) return;
    // A stale touch outside the stage can make every new finger non-primary in WebView.
    if (!e.isPrimary && e.pointerType !== 'touch') return;
    if (dragging) {
        cancelDrag();
        if (!e.isPrimary) return;
    }
    if (!stage.contains(e.target) || e.target.closest('button')) return;
    pendingBoundary = null;
    dragging={id:e.pointerId,x:e.clientX,y:e.clientY,time:performance.now(),dir:0,progress:0,valid:false};
});
document.addEventListener('pointermove', e => {
    if (!dragging || dragging.id!==e.pointerId) return;
    if (e.buttons === 0) { cancelDrag(); return; }
    const dx=e.clientX-dragging.x, dy=e.clientY-dragging.y;
    if (!dragging.dir && Math.abs(dy)>10 && Math.abs(dy)>=Math.abs(dx)) { dragging=null; return; }
    if (scrolling()) return;
    if (!dragging.dir && Math.abs(dx)>10 && Math.abs(dx)>Math.abs(dy)*1.2) {
        if (window.getSelection()?.toString()) { dragging=null; return; }
        dragging.dir = dx<0 ? 1 : -1;
        dragging.valid = begin(dragging.dir);
        stage.setPointerCapture(e.pointerId);
    }
    if (!dragging.dir) return;
    dragging.progress=clamp(-dragging.dir*dx/stage.clientWidth,0,1);
    if (dragging.valid) renderTurn(dragging.dir,dragging.progress,dragging.y-stage.getBoundingClientRect().top);
});
function release(e) {
    const drag=dragging;
    if (!drag || drag.id!==e.pointerId) return;
    dragging=null;
    const dx=e.clientX-drag.x, dy=e.clientY-drag.y;
    if (!drag.dir) {
        const box = stage.getBoundingClientRect();
        // Capture can retarget a release outside the stage back to its original child.
        if (!stage.contains(e.target) || e.clientX < box.left || e.clientX >= box.right ||
            e.clientY < box.top || e.clientY >= box.bottom) return;
        if (Math.hypot(dx,dy)<8 && performance.now()-drag.time<400 && !window.getSelection()?.toString()) {
            const x = (e.clientX-box.left)/box.width, y = (e.clientY-box.top)/box.height;
            if (x>=.28 && x<=.72 && y>=.20 && y<=.80) toggleControls();
            if (!scrolling() && (x<.28 || x>.72)) turn(x<.28 ? -1 : 1);
        }
        return;
    }
    const finish=drag.progress>.24 || (drag.progress>.07 && performance.now()-drag.time<360);
    if (drag.valid) animate(drag.dir,drag.progress,finish?1:0,drag.y-stage.getBoundingClientRect().top);
    else if (finish) boundary(drag.dir);
}
document.addEventListener('pointerup', release);
document.addEventListener('pointercancel', e => {
    if (dragging?.id === e.pointerId) cancelDrag();
});
document.addEventListener('lostpointercapture', e => {
    // The text also loses its implicit capture when a swipe transfers capture to the stage.
    if (dragging?.id === e.pointerId && !stage.hasPointerCapture(e.pointerId)) cancelDrag();
});
document.addEventListener('pointerout', e => {
    if (dragging?.id === e.pointerId && e.relatedTarget === null) cancelDrag();
});
window.addEventListener('blur', cancelDrag);
document.addEventListener('visibilitychange', () => { if (document.hidden) cancelDrag(); });
document.addEventListener('keydown',e=>{
    if (!modalOpen() && ['ArrowRight','ArrowLeft'].includes(e.key)) { e.preventDefault(); turn(e.key==='ArrowRight'?1:-1); }
});
sheet.addEventListener('scroll',() => {
    if (!scrolling() || scrollFrame || !chapter) return;
    scrollFrame=requestAnimationFrame(()=>{
        scrollFrame=0;
        if (!reflowFrame) updateScrollPosition();
    });
},{passive:true});
new ResizeObserver(scheduleLayout).observe(stage);
document.fonts?.addEventListener('loadingdone', scheduleLayout);
emit('ready');
