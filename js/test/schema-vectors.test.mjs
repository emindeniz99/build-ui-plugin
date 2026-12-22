// The checker and the preview against the vectors SchemaTest runs on the
// controller: one file, so a keyword that only one side knows fails a test.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { checkSchema } from '../scripts/check.mjs';
import { validate } from '../preview/schema.mjs';

const vectors = JSON.parse(readFileSync(
  new URL('../../src/test/resources/io/jenkins/plugins/buildui/json/schema-vectors.json', import.meta.url), 'utf8'));

function findings(schema) {
  const out = [];
  checkSchema(schema, '', (level, message) => out.push(`${level}: ${message}`));
  return out;
}

for (const { name, schema, cases } of vectors.values) {
  test(`values: ${name}`, () => {
    assert.deepEqual(findings(schema), [], 'the checker accepts the schema');
    for (const { value, errors } of cases) assert.deepEqual(validate(schema, value), errors, JSON.stringify(value));
  });
}

for (const { schema, error } of vectors.refused) {
  test(`refused: ${JSON.stringify(schema)}`, () => assert.deepEqual(findings(schema), [`error: ${error}`]));
}
