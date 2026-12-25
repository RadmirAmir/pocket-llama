'use strict';
// Loaded only by Playwright, never by the application. The CI frontend job pins
// the engine and sets the file path. Without that variable local smoke tests
// remain usable with only Playwright installed.
const fs = require('node:fs');
const assert = require('node:assert/strict');
const script = process.env.STUDIO_AXE_PATH && fs.readFileSync(process.env.STUDIO_AXE_PATH, 'utf8');

async function checkAccessibility(page, screen, report) {
  if (!script) return;
  if (!(await page.evaluate(() => typeof window.axe?.run === 'function'))) await page.evaluate(script);
  const violations = await page.evaluate(async () => {
    const checks = await window.axe.run(document, {
      runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'] }
    });
    return checks.violations.map((v) => ({
      rule: v.id,
      impact: v.impact,
      nodes: v.nodes.map((n) => ({ target: n.target, summary: n.failureSummary }))
    }));
  });
  if (report) report.push({ screen, violations });
  else assert.deepEqual(violations, [], 'Accessibility ' + screen + ' ' + JSON.stringify(violations));
}

module.exports = { checkAccessibility };
