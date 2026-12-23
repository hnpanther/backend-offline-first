const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const editor = require('../../main/resources/static/js/report-editor.js');
const samples = JSON.parse(fs.readFileSync(path.join(__dirname, '../../main/resources/reporting/samples.json'), 'utf8'))
    .map((sample) => ({...sample, sql: sample.lines.join('\n')}));

test('nothing of the statement is lost or changed by colouring it', () => {
    for (const text of [...samples.map((sample) => sample.sql), "SELECT 'a''b", '/* open', '"x', ':', '::', '']) {
        assert.equal(editor.tokens(text).map((token) => token[1]).join(''), text);
    }
});

test('a filter is a :name in the statement, never in a string, a comment, a heading or a cast', () => {
    const text = `SELECT a::text, ':no', "x:nor" /* :never */ -- :not
        FROM rounds WHERE unit_id = :unit AND at > :from_date AND unit_id = :unit AND t = '12:30'`;
    assert.deepEqual(editor.names(text), ['unit', 'from_date']);
});

test('the date and unit filters are guessed from their names, and what the author set stays', () => {
    const found = editor.filtersFor('… :from_date :to_date :unit :unit_ids :current_user_id :word', [{name: 'word', type: 'NUMBER', label: 'عدد'}]);
    assert.deepEqual(found.map((one) => [one.name, one.type]), [['from_date', 'DATE_FROM'], ['to_date', 'DATE_TO'], ['unit', 'UNIT'], ['word', 'NUMBER']]);
    assert.equal(editor.filtersFor(':unit_ids', [])[0].name, 'unit');
});

test('every sample declares exactly the filters its statement uses', () => {
    for (const sample of samples) {
        assert.deepEqual(editor.filtersFor(sample.sql, sample.parameters).map((one) => one.name).sort(), sample.parameters.map((one) => one.name).sort(), sample.id);
    }
});
