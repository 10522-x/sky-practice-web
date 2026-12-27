// Pure-JS Zero-Dependency ISO/IEC 18004 QR Code Generator (Byte Mode, Versions 1..30, ECC L/M)

const UTF8 = new TextEncoder();

// ISO/IEC 18004 Table 9: EC codewords per block and total EC block count for Versions 1..30
const EC_CODEWORDS_PER_BLOCK = {
  L: [
    -1,
    7, 10, 15, 20, 26, 18, 20, 24, 30, 18,
    20, 24, 26, 30, 22, 24, 28, 30, 28, 28,
    28, 28, 30, 30, 26, 28, 30, 30, 30, 30,
  ],
  M: [
    -1,
    10, 16, 26, 18, 24, 16, 18, 22, 22, 26,
    30, 22, 22, 24, 24, 28, 28, 26, 26, 26,
    26, 28, 28, 28, 28, 28, 28, 28, 28, 28,
  ],
};

const NUM_ERROR_CORRECTION_BLOCKS = {
  L: [
    -1,
    1, 1, 1, 1, 1, 2, 2, 2, 2, 4,
    4, 4, 4, 4, 6, 6, 6, 6, 7, 8,
    8, 9, 9, 10, 12, 12, 12, 13, 14, 15,
  ],
  M: [
    -1,
    1, 1, 1, 2, 2, 4, 4, 4, 5, 5,
    5, 8, 9, 9, 10, 10, 11, 13, 14, 16,
    17, 17, 18, 20, 21, 23, 25, 26, 28, 29,
  ],
};

const ECC_FORMAT_BITS = { L: 1, M: 0 };

// Precompute GF(256) with primitive polynomial 0x11D
const GF_EXP = new Uint8Array(512);
const GF_LOG = new Uint8Array(256);
{
  let x = 1;
  for (let i = 0; i < 255; i += 1) {
    GF_EXP[i] = x;
    GF_LOG[x] = i;
    x <<= 1;
    if (x & 0x100) x ^= 0x11d;
  }
  for (let i = 255; i < 512; i += 1) GF_EXP[i] = GF_EXP[i - 255];
}

function gfMul(a, b) {
  if (a === 0 || b === 0) return 0;
  return GF_EXP[GF_LOG[a] + GF_LOG[b]];
}

function rsGeneratorPoly(degree) {
  let poly = new Uint8Array([1]);
  for (let i = 0; i < degree; i += 1) {
    const next = new Uint8Array(poly.length + 1);
    const root = GF_EXP[i];
    for (let j = 0; j < poly.length; j += 1) {
      next[j] ^= poly[j];
      next[j + 1] ^= gfMul(poly[j], root);
    }
    poly = next;
  }
  return poly;
}

function rsComputeRemainder(data, ecLen) {
  const gen = rsGeneratorPoly(ecLen);
  const rem = new Uint8Array(ecLen);
  for (let i = 0; i < data.length; i += 1) {
    const factor = data[i] ^ rem[0];
    rem.copyWithin(0, 1);
    rem[ecLen - 1] = 0;
    for (let j = 0; j < ecLen; j += 1) {
      rem[j] ^= gfMul(gen[j + 1], factor);
    }
  }
  return rem;
}

function rawDataModules(version) {
  const size = version * 4 + 17;
  let result = (16 * version + 128) * version + 64;
  if (version >= 2) {
    const numAlign = Math.floor(version / 7) + 2;
    result -= (25 * numAlign - 10) * numAlign - 55;
    if (version >= 7) result -= 36;
  }
  // Sanity: matches size*size minus function patterns
  void size;
  return result;
}

function dataCodewordCapacity(version, ecc) {
  const totalCodewords = Math.floor(rawDataModules(version) / 8);
  return totalCodewords - EC_CODEWORDS_PER_BLOCK[ecc][version] * NUM_ERROR_CORRECTION_BLOCKS[ecc][version];
}

function alignmentPositions(version) {
  if (version === 1) return [];
  const numAlign = Math.floor(version / 7) + 2;
  const step = Math.ceil((version * 4 + 4) / (numAlign * 2 - 2)) * 2;
  const result = [6];
  for (let pos = version * 4 + 10; result.length < numAlign; pos -= step) {
    result.splice(1, 0, pos);
  }
  return result;
}

function pickVersion(byteLength, ecc) {
  for (let version = 1; version <= 30; version += 1) {
    const countBits = version < 10 ? 8 : 16;
    const neededBits = 4 + countBits + byteLength * 8;
    const capBits = dataCodewordCapacity(version, ecc) * 8;
    if (neededBits <= capBits) return version;
  }
  throw new Error(`二维码数据过长（${byteLength} 字节，超出 V30-${ecc} 容量）`);
}

function buildDataCodewords(bytes, version, ecc) {
  const capCodewords = dataCodewordCapacity(version, ecc);
  const capBits = capCodewords * 8;
  const bits = [];
  const pushBits = (value, len) => {
    for (let i = len - 1; i >= 0; i -= 1) bits.push((value >>> i) & 1);
  };
  // Mode 0100 (Byte)
  pushBits(0b0100, 4);
  pushBits(bytes.length, version < 10 ? 8 : 16);
  for (let i = 0; i < bytes.length; i += 1) pushBits(bytes[i], 8);
  // Terminator
  pushBits(0, Math.min(4, capBits - bits.length));
  // Pad to byte boundary
  while (bits.length % 8 !== 0) bits.push(0);
  const out = new Uint8Array(capCodewords);
  let byteIdx = 0;
  for (let i = 0; i < bits.length; i += 8) {
    let b = 0;
    for (let j = 0; j < 8; j += 1) b = (b << 1) | bits[i + j];
    out[byteIdx++] = b;
  }
  let padToggle = 0;
  while (byteIdx < capCodewords) {
    out[byteIdx++] = padToggle === 0 ? 0xec : 0x11;
    padToggle ^= 1;
  }
  return out;
}

function interleaveBlocks(dataCodewords, version, ecc) {
  const numBlocks = NUM_ERROR_CORRECTION_BLOCKS[ecc][version];
  const ecLen = EC_CODEWORDS_PER_BLOCK[ecc][version];
  const rawTotal = Math.floor(rawDataModules(version) / 8);
  const numShortBlocks = numBlocks - (rawTotal % numBlocks);
  const shortBlockLen = Math.floor(rawTotal / numBlocks);

  const blocks = [];
  const ecBlocks = [];
  let offset = 0;
  for (let i = 0; i < numBlocks; i += 1) {
    const dataLen = shortBlockLen - ecLen + (i < numShortBlocks ? 0 : 1);
    const block = dataCodewords.subarray(offset, offset + dataLen);
    offset += dataLen;
    blocks.push(block);
    ecBlocks.push(rsComputeRemainder(block, ecLen));
  }

  const out = new Uint8Array(rawTotal);
  let pos = 0;
  const maxDataLen = shortBlockLen - ecLen + (numShortBlocks < numBlocks ? 1 : 0);
  for (let col = 0; col < maxDataLen; col += 1) {
    for (let b = 0; b < numBlocks; b += 1) {
      if (col < blocks[b].length) out[pos++] = blocks[b][col];
    }
  }
  for (let col = 0; col < ecLen; col += 1) {
    for (let b = 0; b < numBlocks; b += 1) {
      out[pos++] = ecBlocks[b][col];
    }
  }
  return out;
}

function createFunctionMatrix(version) {
  const size = version * 4 + 17;
  const modules = Array.from({ length: size }, () => new Uint8Array(size));
  const isFunc = Array.from({ length: size }, () => new Uint8Array(size));

  const setFunc = (x, y, dark) => {
    if (x < 0 || y < 0 || x >= size || y >= size) return;
    modules[y][x] = dark ? 1 : 0;
    isFunc[y][x] = 1;
  };

  // Timing patterns
  for (let i = 0; i < size; i += 1) {
    setFunc(6, i, i % 2 === 0);
    setFunc(i, 6, i % 2 === 0);
  }

  // Finder patterns + 1-module white separator
  const drawFinder = (cx, cy) => {
    for (let dy = -4; dy <= 4; dy += 1) {
      for (let dx = -4; dx <= 4; dx += 1) {
        const dist = Math.max(Math.abs(dx), Math.abs(dy));
        setFunc(cx + dx, cy + dy, dist !== 2 && dist !== 4);
      }
    }
  };
  drawFinder(3, 3);
  drawFinder(size - 4, 3);
  drawFinder(3, size - 4);

  // Alignment patterns
  const align = alignmentPositions(version);
  for (let i = 0; i < align.length; i += 1) {
    for (let j = 0; j < align.length; j += 1) {
      if ((i === 0 && j === 0) || (i === 0 && j === align.length - 1) || (i === align.length - 1 && j === 0)) {
        continue;
      }
      const cx = align[i];
      const cy = align[j];
      for (let dy = -2; dy <= 2; dy += 1) {
        for (let dx = -2; dx <= 2; dx += 1) {
          setFunc(cx + dx, cy + dy, Math.max(Math.abs(dx), Math.abs(dy)) !== 1);
        }
      }
    }
  }

  // Reserve format info (drawn with dummy mask 0 first)
  drawFormatBits(modules, isFunc, size, "L", 0);

  // Version info for version >= 7
  if (version >= 7) {
    let rem = version;
    for (let i = 0; i < 12; i += 1) rem = (rem << 1) ^ ((rem >>> 11) * 0x1f25);
    const bits = (version << 12) | rem;
    for (let i = 0; i < 18; i += 1) {
      const dark = ((bits >>> i) & 1) !== 0;
      const a = size - 11 + (i % 3);
      const b = Math.floor(i / 3);
      setFunc(a, b, dark);
      setFunc(b, a, dark);
    }
  }

  return { size, modules, isFunc };
}

function drawFormatBits(modules, isFunc, size, ecc, mask) {
  const data = (ECC_FORMAT_BITS[ecc] << 3) | mask;
  let rem = data;
  for (let i = 0; i < 10; i += 1) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
  const bits = ((data << 10) | rem) ^ 0x5412;

  const set = (x, y, dark) => {
    modules[y][x] = dark ? 1 : 0;
    isFunc[y][x] = 1;
  };

  for (let i = 0; i <= 5; i += 1) set(8, i, ((bits >>> i) & 1) !== 0);
  set(8, 7, ((bits >>> 6) & 1) !== 0);
  set(8, 8, ((bits >>> 7) & 1) !== 0);
  set(7, 8, ((bits >>> 8) & 1) !== 0);
  for (let i = 9; i < 15; i += 1) set(14 - i, 8, ((bits >>> i) & 1) !== 0);

  for (let i = 0; i < 8; i += 1) set(size - 1 - i, 8, ((bits >>> i) & 1) !== 0);
  for (let i = 8; i < 15; i += 1) set(8, size - 15 + i, ((bits >>> i) & 1) !== 0);
  set(8, size - 8, true); // Always-dark module
}

function placeCodewords(modules, isFunc, size, codewords) {
  let bitIdx = 0;
  const totalBits = codewords.length * 8;
  for (let right = size - 1; right >= 1; right -= 2) {
    if (right === 6) right = 5;
    const upward = ((right + 1) & 2) === 0;
    for (let vert = 0; vert < size; vert += 1) {
      const y = upward ? size - 1 - vert : vert;
      for (let j = 0; j < 2; j += 1) {
        const x = right - j;
        if (!isFunc[y][x]) {
          let dark = 0;
          if (bitIdx < totalBits) {
            dark = (codewords[bitIdx >>> 3] >>> (7 - (bitIdx & 7))) & 1;
            bitIdx += 1;
          }
          modules[y][x] = dark;
        }
      }
    }
  }
}

function applyMask(modules, isFunc, size, mask) {
  for (let y = 0; y < size; y += 1) {
    for (let x = 0; x < size; x += 1) {
      if (isFunc[y][x]) continue;
      let invert = false;
      switch (mask) {
        case 0: invert = (x + y) % 2 === 0; break;
        case 1: invert = y % 2 === 0; break;
        case 2: invert = x % 3 === 0; break;
        case 3: invert = (x + y) % 3 === 0; break;
        case 4: invert = (Math.floor(x / 3) + Math.floor(y / 2)) % 2 === 0; break;
        case 5: invert = ((x * y) % 2) + ((x * y) % 3) === 0; break;
        case 6: invert = (((x * y) % 2) + ((x * y) % 3)) % 2 === 0; break;
        case 7: invert = (((x + y) % 2) + ((x * y) % 3)) % 2 === 0; break;
      }
      if (invert) modules[y][x] ^= 1;
    }
  }
}

function evaluatePenalty(modules, size) {
  let penalty = 0;
  // Rule 1: 5+ same-color consecutive modules in rows and columns
  for (let y = 0; y < size; y += 1) {
    let runColor = modules[y][0];
    let runLen = 1;
    for (let x = 1; x < size; x += 1) {
      if (modules[y][x] === runColor) {
        runLen += 1;
        if (runLen === 5) penalty += 3;
        else if (runLen > 5) penalty += 1;
      } else {
        runColor = modules[y][x];
        runLen = 1;
      }
    }
  }
  for (let x = 0; x < size; x += 1) {
    let runColor = modules[0][x];
    let runLen = 1;
    for (let y = 1; y < size; y += 1) {
      if (modules[y][x] === runColor) {
        runLen += 1;
        if (runLen === 5) penalty += 3;
        else if (runLen > 5) penalty += 1;
      } else {
        runColor = modules[y][x];
        runLen = 1;
      }
    }
  }
  // Rule 2: 2x2 blocks of same color
  for (let y = 0; y < size - 1; y += 1) {
    for (let x = 0; x < size - 1; x += 1) {
      const c = modules[y][x];
      if (c === modules[y][x + 1] && c === modules[y + 1][x] && c === modules[y + 1][x + 1]) {
        penalty += 3;
      }
    }
  }
  // Rule 3: Finder-like 1:1:3:1:1 patterns (with 4 light on either side)
  const patA = [1, 0, 1, 1, 1, 0, 1, 0, 0, 0, 0];
  const patB = [0, 0, 0, 0, 1, 0, 1, 1, 1, 0, 1];
  for (let y = 0; y < size; y += 1) {
    for (let x = 0; x <= size - 11; x += 1) {
      let matchA = true; let matchB = true;
      for (let k = 0; k < 11; k += 1) {
        if (modules[y][x + k] !== patA[k]) matchA = false;
        if (modules[y][x + k] !== patB[k]) matchB = false;
      }
      if (matchA || matchB) penalty += 40;
    }
  }
  for (let x = 0; x < size; x += 1) {
    for (let y = 0; y <= size - 11; y += 1) {
      let matchA = true; let matchB = true;
      for (let k = 0; k < 11; k += 1) {
        if (modules[y + k][x] !== patA[k]) matchA = false;
        if (modules[y + k][x] !== patB[k]) matchB = false;
      }
      if (matchA || matchB) penalty += 40;
    }
  }
  // Rule 4: Dark/light balance
  let dark = 0;
  for (let y = 0; y < size; y += 1) {
    for (let x = 0; x < size; x += 1) dark += modules[y][x];
  }
  const total = size * size;
  const k = Math.floor(Math.abs(dark * 20 - total * 10) / total);
  penalty += k * 10;
  return penalty;
}

export function generateQrMatrix(text, { ecc = "L" } = {}) {
  const level = ecc === "M" ? "M" : "L";
  const bytes = text instanceof Uint8Array ? text : UTF8.encode(String(text ?? ""));
  const version = pickVersion(bytes.length, level);
  const dataCodewords = buildDataCodewords(bytes, version, level);
  const allCodewords = interleaveBlocks(dataCodewords, version, level);

  const { size, modules, isFunc } = createFunctionMatrix(version);
  placeCodewords(modules, isFunc, size, allCodewords);

  let bestMask = 0;
  let bestPenalty = Infinity;
  for (let mask = 0; mask < 8; mask += 1) {
    applyMask(modules, isFunc, size, mask);
    drawFormatBits(modules, isFunc, size, level, mask);
    const p = evaluatePenalty(modules, size);
    if (p < bestPenalty) {
      bestPenalty = p;
      bestMask = mask;
    }
    applyMask(modules, isFunc, size, mask); // undo
  }
  applyMask(modules, isFunc, size, bestMask);
  drawFormatBits(modules, isFunc, size, level, bestMask);

  return { version, size, ecc: level, mask: bestMask, matrix: modules };
}

export function renderQrSvg(
  text,
  { ecc = "L", quietZone = 4, darkColor = "#102838", lightColor = "#ffffff", sizePx = 240 } = {},
) {
  const { size, matrix, version } = generateQrMatrix(text, { ecc });
  const total = size + quietZone * 2;
  const parts = [];
  for (let y = 0; y < size; y += 1) {
    let x = 0;
    while (x < size) {
      if (!matrix[y][x]) {
        x += 1;
        continue;
      }
      let run = 1;
      while (x + run < size && matrix[y][x + run]) run += 1;
      parts.push(`M${x + quietZone},${y + quietZone}h${run}v1h-${run}z`);
      x += run;
    }
  }
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${total} ${total}" width="${sizePx}" height="${sizePx}" shape-rendering="crispEdges" role="img" aria-label="SPZ1 二维码 (V${version})"><rect width="${total}" height="${total}" fill="${lightColor}"/><path d="${parts.join("")}" fill="${darkColor}"/></svg>`;
}

export function renderQrCanvas(
  canvas,
  text,
  { ecc = "L", quietZone = 4, moduleSize = 6, darkColor = "#102838", lightColor = "#ffffff" } = {},
) {
  const qr = generateQrMatrix(text, { ecc });
  const total = qr.size + quietZone * 2;
  const dim = total * moduleSize;
  canvas.width = dim;
  canvas.height = dim;
  const ctx = canvas.getContext("2d");
  ctx.fillStyle = lightColor;
  ctx.fillRect(0, 0, dim, dim);
  ctx.fillStyle = darkColor;
  for (let y = 0; y < qr.size; y += 1) {
    for (let x = 0; x < qr.size; x += 1) {
      if (qr.matrix[y][x]) {
        ctx.fillRect((x + quietZone) * moduleSize, (y + quietZone) * moduleSize, moduleSize, moduleSize);
      }
    }
  }
  return qr;
}
