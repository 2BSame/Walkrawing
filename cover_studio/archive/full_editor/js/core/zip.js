/* ZIP 읽기: Sensor Logger 내보내기 zip을 압축 풀지 않고 바로 연다.
 *
 * 외부 라이브러리 없이 브라우저 내장 DecompressionStream('deflate-raw')를 쓴다
 * (Chrome·Edge 103+, Safari 16.4+, Firefox 113+). 인터넷이 없어도 된다.
 */
(function (WC) {
  'use strict';

  const u16 = (b, o) => b[o] | (b[o + 1] << 8);
  const u32 = (b, o) => (b[o] | (b[o + 1] << 8) | (b[o + 2] << 16) | (b[o + 3] << 24)) >>> 0;
  const u64 = (b, o) => u32(b, o) + u32(b, o + 4) * 4294967296;

  async function inflateRaw(bytes) {
    if (typeof DecompressionStream === 'undefined') {
      throw new Error('이 브라우저는 zip을 풀 수 없습니다. Chrome이나 Edge 최신 버전을 쓰거나, zip을 풀어 폴더로 여세요.');
    }
    const stream = new Blob([bytes]).stream().pipeThrough(new DecompressionStream('deflate-raw'));
    return new Uint8Array(await new Response(stream).arrayBuffer());
  }

  // 반환: [{name, size, read(): Promise<Uint8Array>}]
  async function readZip(file) {
    const buf = new Uint8Array(await file.arrayBuffer());
    const n = buf.length;
    let eocd = -1;
    for (let i = n - 22; i >= Math.max(0, n - 65557); i--) {
      if (u32(buf, i) === 0x06054b50) { eocd = i; break; }
    }
    if (eocd < 0) throw new Error(`${file.name}: zip 파일이 아니거나 손상되었습니다.`);

    let count = u16(buf, eocd + 10);
    let cdOffset = u32(buf, eocd + 16);
    if (count === 0xffff || cdOffset === 0xffffffff) {          // zip64
      const loc = eocd - 20;
      if (loc >= 0 && u32(buf, loc) === 0x07064b50) {
        const z64 = u64(buf, loc + 8);
        count = u64(buf, z64 + 32);
        cdOffset = u64(buf, z64 + 48);
      }
    }

    const dec = new TextDecoder('utf-8');
    const entries = [];
    let p = cdOffset;
    for (let k = 0; k < count; k++) {
      if (u32(buf, p) !== 0x02014b50) break;
      const method = u16(buf, p + 10);
      let csize = u32(buf, p + 20);
      let usize = u32(buf, p + 24);
      const nameLen = u16(buf, p + 28), extraLen = u16(buf, p + 30), commentLen = u16(buf, p + 32);
      let local = u32(buf, p + 42);
      const name = dec.decode(buf.subarray(p + 46, p + 46 + nameLen));
      // zip64 추가 필드
      let e = p + 46 + nameLen;
      const eEnd = e + extraLen;
      while (e + 4 <= eEnd) {
        const id = u16(buf, e), size = u16(buf, e + 2);
        if (id === 0x0001) {
          let q = e + 4;
          if (usize === 0xffffffff) { usize = u64(buf, q); q += 8; }
          if (csize === 0xffffffff) { csize = u64(buf, q); q += 8; }
          if (local === 0xffffffff) { local = u64(buf, q); }
        }
        e += 4 + size;
      }
      p = eEnd + commentLen;
      if (name.endsWith('/')) continue;
      const entry = {
        name, size: usize,
        read: async () => {
          const ln = u16(buf, local + 26), le = u16(buf, local + 28);
          const start = local + 30 + ln + le;
          const data = buf.subarray(start, start + csize);
          if (method === 0) return data;
          if (method === 8) return inflateRaw(data);
          throw new Error(`${name}: 지원하지 않는 압축 방식(${method})`);
        },
      };
      entries.push(entry);
    }
    return entries;
  }

  WC.readZip = readZip;
})(window.WC = window.WC || {});
