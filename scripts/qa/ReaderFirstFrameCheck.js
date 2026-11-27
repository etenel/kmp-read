async page => {
  let release;
  const fontGate = new Promise(resolve => { release = resolve; });
  await page.route('**/fonts/reader-song.otf', async route => { await fontGate; await route.continue(); });
  await page.goto('http://127.0.0.1:18093/index.html?cold-font=1', {waitUntil:'domcontentloaded'});
  await page.evaluate(() => {
    window.reader.setChapter({id:'font-qa',title:'第一章 字体测试',text:'山川与日月，阅读正文。'.repeat(700),index:0,total:1,anchor:1800});
  });
  const beforeSettings = await page.locator('#stage').evaluate(node => getComputedStyle(node).visibility);
  await page.evaluate(() => window.reader.setEnvironment({dark:true,scale:1,settings:{family:'serif',size:25}}));
  await page.waitForTimeout(250);
  const beforeFont = await page.evaluate(() => ({hidden:getComputedStyle(document.querySelector('#stage')).visibility, paper:getComputedStyle(document.body).backgroundColor}));
  if (beforeSettings !== 'hidden' || beforeFont.hidden !== 'hidden' || beforeFont.paper !== 'rgba(0, 0, 0, 0)') throw Error('Content was shown before initial settings/font');
  await page.evaluate(() => { readerFontsReady.then(() => { scheduleLayout(); scheduleLayout(); }); });
  release();
  await page.waitForFunction(() => !document.documentElement.hasAttribute('data-starting'));
  const measure = () => ({font:document.fonts.check('18px "Reader Song"'),size:getComputedStyle(document.querySelector('.manuscript')).fontSize, paper:getComputedStyle(document.body).backgroundColor, width:document.querySelector('.flow').scrollWidth,position:document.querySelector('.flow').style.transform});
  const first = await page.evaluate(measure);
  await page.waitForTimeout(700);
  const later = await page.evaluate(measure);
  if (!first.font || first.size !== '25px' || JSON.stringify(first)!==JSON.stringify(later)) throw Error('First visible layout changed');
  await page.unroute('**/fonts/reader-song.otf');
  return {beforeSettings,beforeFont,first,later,passed:true};
}
