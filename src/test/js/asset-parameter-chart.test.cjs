const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

/*
 * The trend chart's threshold lines. A band is not one number for the whole history: each
 * reading carries the bounds frozen on its sheet, and a later edit must step the line rather
 * than repaint the past. A null bound is a gap. The extra trailing category is what gives the
 * last reading's band a segment to draw; the value itself stays null there.
 *
 *   node --test src/test/js/asset-parameter-chart.test.cjs
 */
const source = fs.readFileSync('src/main/resources/static/js/asset-parameter-chart.js', 'utf8');
const context = {
    document: { getElementById: () => null },
    Chart: undefined,
    Date
};
vm.createContext(context);
vm.runInContext(source, context);
const modelOf = context.assetParameterChartModel;
const bandOf = context.assetParameterBandDataset;

test('a retuned band steps at the reading that first used it, and the last band stays visible', () => {
    const model = modelOf({
        points: [
            { timestamp: 1_700_000_000_000, value: 10, dangerMax: 40 },
            { timestamp: 1_700_000_360_000, value: 12, dangerMax: 40 },
            { timestamp: 1_700_000_720_000, value: 18, dangerMax: 55 }
        ]
    });
    assert.equal(model.plotted.length, 4);
    assert.equal(model.plotted[3].value, null);
    assert.equal(model.labels[3], '');
    const danger = bandOf(model.plotted, 'dangerMax', '#ef4444', 'خطر · حداکثر');
    assert.deepEqual(danger.data, [40, 40, 55, 55]);
    assert.equal(danger.stepped, 'after');
    assert.equal(danger.spanGaps, false);
});

test('a point is labelled with the site time whatever zone the browser is in', () => {
    const own = process.env.TZ;
    const at = Date.parse('2026-12-24T23:30:00+03:30');
    const site = new Date(at).toLocaleString('fa-IR',
        { timeZone: 'Asia/Tehran', month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' });
    assert.match(site, /۲۳:۳۰/);
    try {
        for (const zone of ['Asia/Tokyo', 'UTC', 'America/Los_Angeles']) {
            process.env.TZ = zone;
            assert.equal(modelOf({ points: [{ timestamp: at, value: 1 }] }).labels[0], site, zone);
        }
    } finally {
        if (own === undefined) delete process.env.TZ; else process.env.TZ = own;
    }
});

test('a reading with no frozen band breaks the line instead of borrowing a neighbour', () => {
    const model = modelOf({
        points: [
            { timestamp: 1, value: 10, warningMax: 20 },
            { timestamp: 2, value: 11, warningMax: null },
            { timestamp: 3, value: 9, warningMax: 30 }
        ]
    });
    const warning = bandOf(model.plotted, 'warningMax', '#f59e0b', 'هشدار · حداکثر');
    assert.deepEqual(warning.data, [20, null, 30, 30]);
});

test('a bound nobody recorded is not a dataset', () => {
    const model = modelOf({ points: [{ timestamp: 1, value: 4, dangerMax: 9 }] });
    assert.equal(bandOf(model.plotted, 'warningMin', '#f59e0b', 'هشدار · حداقل'), null);
});

test('a point names the round or the form filing it came from, and the continuation says nothing', () => {
    const sourceOf = context.assetParameterPointSource;
    assert.equal(sourceOf({ timestamp: 1, value: 4, logSheetId: 12 }), 'منبع: لاگ‌شیت #12');
    assert.equal(sourceOf({ timestamp: 2, value: 5, logSheetId: null, formSubmissionId: 7 }), 'منبع: فرم #7');
    const model = modelOf({ points: [{ timestamp: 1, value: 4, logSheetId: 12 }] });
    assert.equal(sourceOf(model.plotted[model.plotted.length - 1]), '');
});

test('a form reading is purple and a round blue', () => {
    assert.equal(context.assetParameterPointColor({ formSubmissionId: 9, value: 1 }), '#7c3aed');
    assert.equal(context.assetParameterPointColor({ logSheetId: 4, value: 1 }), '#2563eb');
});

test('the segment into a reading recorded as a rate jump is yellow, and only that one', () => {
    const model = modelOf({
        points: [
            { timestamp: 1, value: 10, logSheetId: 1, rateBreach: false },
            { timestamp: 2, value: 60, formSubmissionId: 7, rateBreach: true },
            { timestamp: 3, value: 61, logSheetId: 2, rateBreach: false }
        ]
    });
    const colour = i => context.assetParameterSegmentColor(model.plotted, i);
    assert.equal(colour(1), '#eab308');
    assert.equal(colour(2), undefined);
    // The continuation category after the last reading is never a jump.
    assert.equal(colour(3), undefined);
    assert.equal(colour(99), undefined);
});

test('the tooltip names the source and says when the reading was a jump', () => {
    assert.equal(context.assetParameterPointFooter({ formSubmissionId: 7, value: 60, rateBreach: true }),
        'منبع: فرم #7\nتغییر بیش از حد مجاز نسبت به قرائت قبلی');
    assert.equal(context.assetParameterPointFooter({ logSheetId: 2, value: 61, rateBreach: false }),
        'منبع: لاگ‌شیت #2');
});
