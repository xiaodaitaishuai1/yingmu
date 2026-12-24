export interface DetailLoadTokens {
  mediaKey: string;
  detailSeq: number;
  relatedSeq: number;
}

/**
 * 播放页异步会话代次状态机：将详情加载、选集播放地址解析、相关推荐加载拆分为独立令牌，
 * 既避免选集切换递增序号导致详情 loading 无法归零，也在页内切剧或退出时立即废止旧异步结果。
 */
export class VideoPageSession {
  private active: boolean = true;
  private requestedKey: string = '';
  private detailSeq: number = 0;
  private episodeSeq: number = 0;
  private relatedSeq: number = 0;

  activate(): void {
    this.active = true;
  }

  deactivate(): void {
    this.active = false;
    this.requestedKey = '';
    this.detailSeq++;
    this.episodeSeq++;
    this.relatedSeq++;
  }

  isActive(): boolean {
    return this.active;
  }

  // 详情成功前页面会清空旧内容，重试仍需沿用上次请求的目标。
  beginDetailLoad(mediaKey?: string): DetailLoadTokens {
    if (mediaKey !== undefined) this.requestedKey = mediaKey;
    const detailSeq = ++this.detailSeq;
    this.episodeSeq++;
    const relatedSeq = ++this.relatedSeq;
    return { mediaKey: this.requestedKey, detailSeq: detailSeq, relatedSeq: relatedSeq };
  }

  isCurrentDetail(seq: number): boolean {
    return this.active && seq === this.detailSeq;
  }

  beginEpisodeLoad(): number {
    return ++this.episodeSeq;
  }

  isCurrentEpisode(seq: number): boolean {
    return this.active && seq === this.episodeSeq;
  }

  isCurrentRelated(seq: number, currentMediaKey: string, targetMediaKey: string): boolean {
    return this.active && seq === this.relatedSeq && Boolean(targetMediaKey) && currentMediaKey === targetMediaKey;
  }
}
