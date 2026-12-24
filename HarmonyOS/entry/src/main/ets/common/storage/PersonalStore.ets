import { preferences } from '@kit.ArkData';
import { common } from '@kit.AbilityKit';
import { util } from '@kit.ArkTS';
import { fileIo } from '@kit.CoreFileKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { PersonalRecord, upsertRecord, toggleFavorite } from './RecordPolicy';

type PersonalRecordKey = 'history' | 'favorites';

export interface PersonalRecords {
  favorites: PersonalRecord[];
  history: PersonalRecord[];
}

export class PersonalStore {
  private static filesDir: string = '';
  private static legacy: preferences.Preferences | undefined = undefined;
  private static pending: Promise<void> = Promise.resolve();

  static initialize(context: common.Context): void {
    PersonalStore.filesDir = context.filesDir;
    PersonalStore.legacy = preferences.getPreferencesSync(context, {name:'aiyifan_personal'});
  }

  static read(key: PersonalRecordKey): PersonalRecord[] {
    try {
      return PersonalStore.readStored(key);
    } catch (_) {
      hilog.warn(0x0000, 'PersonalStore', 'Unable to read %{public}s', key);
      return [];
    }
  }

  static async readPersonal(): Promise<PersonalRecords> {
    await PersonalStore.pending;
    return { favorites: PersonalStore.read('favorites'), history: PersonalStore.read('history') };
  }

  private static path(key: PersonalRecordKey): string {
    if (!PersonalStore.filesDir) throw new Error('本地存储尚未初始化');
    return PersonalStore.filesDir + '/aiyifan_' + key + '.json';
  }

  private static readStored(key: PersonalRecordKey): PersonalRecord[] {
    const path = PersonalStore.path(key);
    let raw: string;
    try {
      raw = fileIo.readTextSync(path);
    } catch (error) {
      if ((error as BusinessError).code !== 13900002 || !PersonalStore.legacy) throw error;
      const legacy = PersonalStore.legacy.getSync(key, '[]');
      if (typeof legacy !== 'string') throw new Error('本地记录格式无效');
      raw = legacy;
    }
    const records: PersonalRecord[] = JSON.parse(raw);
    if (!Array.isArray(records)) throw new Error('本地记录格式无效');
    return records.filter((record: PersonalRecord) => !!record && typeof record.mediaKey === 'string');
  }

  private static async write(key: PersonalRecordKey, records: PersonalRecord[]): Promise<void> {
    const path = PersonalStore.path(key);
    // A failed write leaves the last committed file (or legacy preferences) readable.
    const temporary = path + '.tmp';
    const file = await fileIo.open(temporary, fileIo.OpenMode.WRITE_ONLY | fileIo.OpenMode.CREATE | fileIo.OpenMode.TRUNC);
    try {
      const payload = JSON.stringify(records);
      const written = await fileIo.write(file.fd, payload);
      if (written !== new util.TextEncoder().encodeInto(payload).byteLength) throw new Error('本地记录写入不完整');
      await fileIo.fsync(file.fd);
    } finally {
      await fileIo.close(file);
    }
    await fileIo.rename(temporary, path);
  }

  private static update(key: PersonalRecordKey, record: PersonalRecord): Promise<boolean> {
    const operation = PersonalStore.pending.then(async () => {
      const previous = PersonalStore.readStored(key);
      const records = key === 'history' ? upsertRecord(previous, record).slice(0, 200) : toggleFavorite(previous, record);
      await PersonalStore.write(key, records);
      return records.some((item: PersonalRecord) => item.mediaKey === record.mediaKey);
    });
    // Let the caller handle a failed write and allow subsequent writes to proceed.
    PersonalStore.pending = operation.then(() => {}, () => {});
    return operation;
  }

  static async history(record: PersonalRecord): Promise<void> {
    await PersonalStore.update('history', record);
  }

  static removeHistory(mediaKey: string): Promise<void> {
    const operation = PersonalStore.pending.then(async () => {
      const previous = PersonalStore.readStored('history');
      const next = previous.filter((item: PersonalRecord) => item.mediaKey !== mediaKey);
      await PersonalStore.write('history', next);
    });
    PersonalStore.pending = operation.then(() => {}, () => {});
    return operation;
  }

  static favorite(record: PersonalRecord): Promise<boolean> {
    return PersonalStore.update('favorites', record);
  }
}
