// Cases where the app used to show something wrong or to lose something without
// saying so. The timetable is simulated here, nothing goes to the real source.
const path = require('path');
const { test, expect, chromium } = require('@playwright/test');

const FIX = path.join(__dirname, '..', 'test-results', 'fixtures');
const PDF = path.join(FIX, 'muster-billett.pdf');
const QR_PNG = path.join(FIX, 'muster-qr.png');

test.use({ serviceWorkers: 'block' });

const at = (min) => new Date(Date.now() + min * 60000).toISOString();
const departure = (stop) => ({
  stop: { departure: at(20), delay: 0, platform: '7', prognosis: {}, ...stop },
  category: 'IC', number: '1', to: 'Genève-Aéroport',
});
const connection = {
  from: { departure: at(20), platform: '7', delay: 0, prognosis: {}, station: { name: 'Zürich HB' } },
  to: { arrival: at(76), delay: 12, prognosis: {}, station: { name: 'Bern' } },
  duration: '00d00:56:00', transfers: 0, sections: [],
};

/** Every timetable request gets answer(url) as JSON, always with HTTP 200. */
async function timetable(page, answer) {
  await page.route(/transport\.opendata\.ch/, async (r) =>
    r.fulfill({ json: await answer(new URL(r.request().url())), headers: { 'Access-Control-Allow-Origin': '*' } }));
}

async function search(page) {
  await page.getByRole('tab', { name: 'Fahrplan' }).click();
  await page.locator('#conn-from').fill('Zürich HB');
  await page.locator('#conn-to').fill('Bern');
  await page.getByRole('button', { name: 'Verbindungen suchen' }).click();
}

async function openTicketDialog(page, file) {
  await page.getByRole('tab', { name: 'Tickets' }).click();
  await page.getByRole('button', { name: 'Ticket hinzufügen' }).click();
  await page.locator('#t-file').setInputFiles(file);
  await expect(page.locator('#t-status')).toContainText('gelesen', { timeout: 30_000 });
  await expect(page.locator('#t-save')).toBeEnabled({ timeout: 30_000 });
}

test.beforeEach(async ({ page }) => { await page.goto('./'); });

test('Abfahrten: gezeigt wird das aktuelle Gleis, nicht das geplante', async ({ page }) => {
  await timetable(page, () => ({
    station: { name: 'Zürich HB' },
    stationboard: [departure({}), departure({ prognosis: { platform: '9' } }), departure({ platform: '5!' })],
  }));
  await page.getByRole('tab', { name: 'Abfahrten' }).click();
  await page.locator('#board-station').fill('Zürich HB');
  await page.getByRole('button', { name: 'Abfahrten anzeigen' }).click();
  const platforms = page.locator('.board-plat');
  await expect(platforms).toHaveText(['Gl. 7', 'Gl. 9 statt 7', 'Gl. 5 neu']);
  await expect(platforms.nth(0)).not.toHaveClass(/changed/);
  await expect(platforms.nth(1)).toHaveClass(/changed/);
});

test('Verbindung: auch die Verspätung am Ziel steht in der Übersicht', async ({ page }) => {
  await timetable(page, () => ({ connections: [connection] }));
  await search(page);
  await expect(page.locator('.conn-times')).toHaveText(/→ \d\d:\d\d \+12$/);
});

test('Antwort ohne Fahrplandaten ist ein Fehler und löscht das letzte Ergebnis nicht', async ({ page }) => {
  let broken = false;
  await timetable(page, () => (broken ? { errors: [{ message: 'upstream' }] } : { connections: [connection] }));
  await search(page);
  await expect(page.locator('.conn')).toHaveCount(1);

  broken = true;
  for (const time of ['23:58', '23:59']) { // the second search needs the stored result again
    await page.locator('#conn-time').fill(time);
    await page.getByRole('button', { name: 'Verbindungen suchen' }).click();
    await expect(page.locator('#conn-results .stale')).toBeVisible();
    await expect(page.locator('.conn')).toHaveCount(1);
  }
  await expect(page.locator('#conn-results')).not.toContainText('Keine Verbindungen gefunden');
});

test('Vorschläge: eine späte alte Antwort ersetzt die neueren nicht', async ({ page }) => {
  await timetable(page, async (url) => {
    const q = url.searchParams.get('query');
    if (q === 'Be') await new Promise((r) => setTimeout(r, 1500));
    return { stations: [{ name: q === 'Be' ? 'Bellinzona' : 'Bern' }] };
  });
  const old = page.waitForResponse(/query=Be&/);
  await page.locator('#conn-from').fill('Be');
  await page.waitForRequest(/query=Be&/);
  await page.locator('#conn-from').fill('Bern');
  const names = () => page.locator('#stations-from option').evaluateAll((os) => os.map((o) => o.value));
  await expect.poll(names).toEqual(['Bern']);
  await old;
  await page.waitForTimeout(200);
  expect(await names()).toEqual(['Bern']);
});

test('Billett: schlägt das Speichern fehl, bleibt der Dialog samt Billett offen', async ({ page }) => {
  await openTicketDialog(page, QR_PNG);
  await page.evaluate(() => {
    const put = IDBObjectStore.prototype.put;
    IDBObjectStore.prototype.put = function () {
      IDBObjectStore.prototype.put = put; // only the first attempt fails
      throw new DOMException('disk quota', 'QuotaExceededError');
    };
  });
  let message = '';
  page.once('dialog', (d) => { message = d.message(); d.accept(); });
  await page.getByRole('button', { name: 'Speichern' }).click();
  await expect.poll(() => message).toContain('nicht gespeichert');
  expect(message).not.toContain('quota');
  await expect(page.locator('#ticket-dialog')).toBeVisible();

  await page.getByRole('button', { name: 'Speichern' }).click(); // space again: one tap is enough
  await expect(page.locator('#ticket-dialog')).toBeHidden();
  await expect(page.locator('.ticket')).toHaveCount(1);
});

test('Billette nicht lesbar heisst nicht «Noch keine Tickets»', async ({ page }) => {
  await page.addInitScript(() => { IDBFactory.prototype.open = () => { throw new Error('blocked'); }; });
  await page.reload();
  await page.getByRole('tab', { name: 'Tickets' }).click();
  await expect(page.locator('#ticket-list')).toContainText('lassen sich gerade nicht lesen');
});

test.describe('PDF mit mehreren Codes oder vielen Seiten', () => {
  const file = (name) => path.join(FIX, name);

  test.beforeAll(async () => {
    const qr = 'data:image/png;base64,' + require('fs').readFileSync(QR_PNG).toString('base64');
    const img = `<img src="${qr}" style="width:42mm;image-rendering:pixelated">`;
    const sheet = (inner) => `<div style="height:230mm;padding:18mm;break-after:page">${inner}</div>`;
    const browser = await chromium.launch(process.env.PW_CHROMIUM_PATH ? { executablePath: process.env.PW_CHROMIUM_PATH } : {});
    const page = await browser.newPage();
    for (const [name, html] of [
      ['gruppe.pdf', sheet(img + '<div style="height:80mm"></div>' + img) + sheet(img)],
      ['vier.pdf', sheet([1, 2, 3, 4].map(() => `<div>${img}</div>`).join('<div style="height:8mm"></div>'))],
      ['dreieck.pdf', sheet(`<div>${img}</div><div style="height:60mm"></div>${img}<span style="padding:12mm"></span>${img}`)],
      ['zwei-seiten.pdf', sheet(img) + sheet(img + '<div style="height:20mm"></div>' + img)],
      ['lang.pdf', [1, 2, 3, 4, 5, 6].map((n) => sheet(n === 1 ? img : `Seite ${n}`)).join('')],
    ]) {
      await page.setContent(`<body style="margin:0">${html}</body>`, { waitUntil: 'load' });
      await page.pdf({ path: file(name), format: 'A4', printBackground: true });
      if (name === 'vier.pdf') await page.screenshot({ path: file('vier.png'), fullPage: true });
    }
    await browser.close();
  });

  for (const [name, text, mode] of [
    ['gruppe.pdf', /mehrere QR-Codes.*Ganze Seite/, 'Ganze Seite'],
    ['zwei-seiten.pdf', /mehrere QR-Codes.*Ganze Seite/, 'Ganze Seite'],
    ['lang.pdf', /alle Seiten stehen unter «Ganze Seite».*ersten 4 von [67] Seiten.*PDF-Datei/, 'QR gross'],
  ]) {
    test(`${name}: Import und Ansicht sagen, was nicht zu sehen ist`, async ({ page }) => {
      await openTicketDialog(page, file(name));
      await expect(page.locator('#t-status')).toContainText(text);
      await page.getByRole('button', { name: 'Speichern' }).click();
      await page.getByRole('button', { name: 'Zeigen' }).click();
      await expect(page.locator('#viewer-hint')).toContainText(text);
      await expect(page.getByRole('tab', { name: mode })).toHaveAttribute('aria-selected', 'true');
    });
  }

  test('mehrere Codes auf einer Seite: gezeigt wird die ganze Seite, nie nur einer', async ({ page }) => {
    for (const name of ['vier.pdf', 'vier.png', 'dreieck.pdf']) {
      await openTicketDialog(page, file(name));
      await page.getByRole('button', { name: 'Speichern' }).click();
      await page.getByRole('button', { name: 'Zeigen' }).first().click();
      await expect(page.locator('.viewer-page')).toBeVisible();
      await page.reload();
    }
  });

  test('ein gewöhnliches Billett bekommt keinen Zusatz', async ({ page }) => {
    await openTicketDialog(page, PDF);
    await expect(page.locator('#t-status')).toHaveText('PDF gelesen (1 Seite), QR-Code gefunden.');
  });
});
