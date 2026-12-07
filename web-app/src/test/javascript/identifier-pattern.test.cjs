const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const path = require('node:path');

test('os padrões HTML são válidos no modo Unicode Sets usado pelos navegadores modernos', () => {
  const html = readFileSync(path.join(__dirname, '../../main/resources/templates/index.html'), 'utf8');
  const patterns = [...html.matchAll(/pattern="([^"]+)"/g)].map(match => match[1]);
  assert.equal(patterns.length, 2);
  for (const source of patterns) {
    const pattern = new RegExp(`^(?:${source})$`, 'v');
    for (const value of ['IMV001', 'imv-001', 'CASA_123']) assert.equal(pattern.test(value), true, value);
    for (const value of ['', 'A/B', 'A\\B', 'A B', 'A%B', 'A?B', 'A#B', 'ÁBC', '<script>']) assert.equal(pattern.test(value), false, value);
  }
});
