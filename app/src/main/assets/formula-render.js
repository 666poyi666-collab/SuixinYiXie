// Nothing from the vault is interpreted as markup. A multiline display must stay one text node.
function formulaRows(raw) {
  const rows = [];
  let open = "", block = [];
  for (const line of raw.replace(/\r\n?/g, "\n").split("\n")) {
    block.push(line);
    for (let i = 0; i < line.length; i++) {
      const pair = line.slice(i, i + 2);
      if (open && pair === open) { open = ""; i++; }
      else if (!open && pair === "$$") { open = "$$"; i++; }
      else if (!open && pair === "\\[") { open = "\\]"; i++; }
      else if (!open && pair === "\\(") { open = "\\)"; i++; }
      else if (line[i] === "\\") i++;
    }
    if (!open) {
      rows.push(block.join("\n"));
      block = [];
    }
  }
  if (block.length) rows.push(block.join("\n"));
  return rows;
}
if (typeof module !== "undefined") module.exports = { formulaRows };
else {
  const source = document.getElementById("lesson");
  const lines = formulaRows(source.textContent);
  source.textContent = "";
  for (let line of lines) {
    const row = document.createElement("div");
    if (/^#{1,5}\s/.test(line)) { row.className = "heading"; line = line.replace(/^#{1,5}\s+/, ""); }
    if (/^(标准答案|我的原答|解析|我的做题记录|思路|解法|题面|参考答案)$/.test(line)) row.className = "heading";
    if (/^\*\*[^\n]*\*\*$/.test(line)) { row.className = "heading"; line = line.slice(2,-2); }
    row.textContent = line || "\u00a0";
    source.append(row);
  }
  renderMathInElement(source, {
    delimiters: [
      {left:"$$",right:"$$",display:true},
      {left:"\\[",right:"\\]",display:true},
      {left:"\\(",right:"\\)",display:false},
      {left:"$",right:"$",display:false}
    ],
    throwOnError:false, trust:false, strict:"ignore", maxSize:8, maxExpand:320, output:"htmlAndMathml",
    errorColor: getComputedStyle(source).color
  });
  document.fonts.ready.then(()=>{document.documentElement.dataset.rendered = "yes";});
}
