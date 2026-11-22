/* 기록 보관함: 분석한 걸음 기록을 이 브라우저 안(IndexedDB)에 모아 둔다.
 * 한 달치(기록 30개, 약 7MB)도 들어간다. 다른 컴퓨터·다른 브라우저와는 공유되지 않는다.
 * IndexedDB를 쓸 수 없으면(일부 사생활 보호 모드) 페이지를 닫을 때까지만 기억한다.
 */
(function (WC) {
  'use strict';
  const DB = 'walkrawing-cover', STORE = 'records';
  let dbp = null;

  function open() {
    if (!dbp) {
      dbp = new Promise((res, rej) => {
        if (!window.indexedDB) { rej(new Error('IndexedDB 없음')); return; }
        const r = indexedDB.open(DB, 1);
        r.onupgradeneeded = () => r.result.createObjectStore(STORE, { keyPath: 'id' });
        r.onsuccess = () => res(r.result);
        r.onerror = () => rej(r.error);
      });
    }
    return dbp;
  }

  async function tx(mode, fn) {
    const db = await open();
    return new Promise((res, rej) => {
      const t = db.transaction(STORE, mode);
      const st = t.objectStore(STORE);
      const out = fn(st);
      t.oncomplete = () => res(out && out.result !== undefined ? out.result : undefined);
      t.onerror = () => rej(t.error);
    });
  }

  const safe = (p, fallback) => p.catch((e) => { console.warn('기록 보관함:', e); return fallback; });

  WC.storage = {
    all: () => safe(tx('readonly', (st) => st.getAll()), []),
    put: (data) => safe(tx('readwrite', (st) => st.put(data))),
    putMany: (list) => safe(tx('readwrite', (st) => { list.forEach((d) => st.put(d)); })),
    remove: (id) => safe(tx('readwrite', (st) => st.delete(id))),
    clear: () => safe(tx('readwrite', (st) => st.clear())),
  };
})(window.WC = window.WC || {});
