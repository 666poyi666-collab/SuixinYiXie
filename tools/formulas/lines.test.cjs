const {test} = require('node:test');
const assert = require('node:assert/strict');
const {formulaRows} = require('../../app/src/main/assets/formula-render.js');

test("keep multiline displays intact between Chinese paragraphs", () => {
  const matrix = "$$\n\\begin{pmatrix}a&b\\\\[2pt]c&d\\end{pmatrix}\n$$";
  assert.deepEqual(formulaRows("题目\r\n"+matrix+"\n\n解法\n\\[\na+b\n\\]"),["题目",matrix,"","解法","\\[\na+b\n\\]"]);
});
test("escaped markers, adjacent inline math, malformed input never lose text", () => {
  const lines=["\\$$",String.raw`\(x\) 与 $y$`,"$$z$$","答案","\\(","a","\\)","$$","?"];
  const groups=formulaRows(lines.join("\n"));
  assert.equal(groups.join("\n"),lines.join("\n"));
  assert.equal(groups.length,6);
});
