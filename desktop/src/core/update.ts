export interface GithubReleaseAsset {
  name?: string;
  browser_download_url?: string;
}

export interface GithubReleaseItem {
  tag_name?: string;
  draft?: boolean;
  prerelease?: boolean;
  html_url?: string;
  body?: string;
  assets?: GithubReleaseAsset[];
}

export interface SelectedDesktopRelease {
  tagName: string;
  htmlUrl: string;
  releaseNotes: string;
  downloadUrl: string;
}

/**
 * 比较语义化版本号，兼容 pc-v2.3.1 / v2.3.1 / 2.3.1 / pc-v2.4.0-beta.1 等格式。
 * 返回 1 表示 a 更新，0 表示相同，-1 表示 b 更新。
 */
export function compareVersions(a: string, b: string): number {
  const clean = (v: string) =>
    v
      .trim()
      .replace(/^(?:pc-)?v?/i, '')
      .split('-')[0]
      .split('.')
      .map((x) => Number.parseInt(x.replace(/[^0-9]/g, ''), 10) || 0);
  const pa = clean(a);
  const pb = clean(b);
  const len = Math.max(pa.length, pb.length);
  for (let i = 0; i < len; i++) {
    const va = pa[i] ?? 0;
    const vb = pb[i] ?? 0;
    if (va !== vb) return va > vb ? 1 : -1;
  }
  return 0;
}

/**
 * 判断一条 GitHub Release 是否为 Desktop 正式发布（排除 draft、prerelease 及 Android v* 发布）
 */
export function isDesktopRelease(release: GithubReleaseItem | null | undefined): boolean {
  if (!release || release.draft || release.prerelease) return false;
  const tag = String(release.tag_name || '').trim();
  if (!tag) return false;
  if (/^pc-v?\d+/i.test(tag)) return true;

  const assets = Array.isArray(release.assets) ? release.assets : [];
  const hasExe = assets.some((a) => /\.exe$/i.test(String(a.name || '')));
  const hasApk = assets.some((a) => /\.apk$/i.test(String(a.name || '')));
  return hasExe && !hasApk;
}

/**
 * 从 GitHub /releases 列表中筛选出版本号最高的 Desktop 正式发布
 */
export function selectLatestDesktopRelease(
  releases: GithubReleaseItem[],
  fallbackPageUrl: string
): SelectedDesktopRelease | null {
  let best: GithubReleaseItem | null = null;
  let bestTag = '';

  for (const item of releases) {
    if (!isDesktopRelease(item)) continue;
    const tag = String(item.tag_name || '').trim();
    if (!best || compareVersions(tag, bestTag) > 0) {
      best = item;
      bestTag = tag;
    }
  }

  if (!best) return null;

  const htmlUrl = String(best.html_url || '').trim() || fallbackPageUrl;
  const releaseNotes = String(best.body || '').trim();
  const assets = Array.isArray(best.assets) ? best.assets : [];
  const winAsset =
    assets.find((a) => /setup\.exe$/i.test(String(a.name || '')) && a.browser_download_url) ||
    assets.find((a) => /portable\.exe$/i.test(String(a.name || '')) && a.browser_download_url) ||
    assets.find((a) => /\.exe$/i.test(String(a.name || '')) && a.browser_download_url);

  return {
    tagName: bestTag,
    htmlUrl,
    releaseNotes,
    downloadUrl: winAsset?.browser_download_url || htmlUrl,
  };
}
