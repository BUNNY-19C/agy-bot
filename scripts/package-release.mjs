#!/usr/bin/env node
/**
 * Package a clean Agy Bot release zip and compute its SHA-256 digest.
 * Usage:
 *   node scripts/package-release.mjs [--repo <owner/repo>]
 */

import { execFileSync } from 'node:child_process';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const ROOT_DIR = path.resolve(__dirname, '..');

function parseArgs(argv) {
  const out = { repo: '' };
  for (let i = 0; i < argv.length; i += 1) {
    if (argv[i] === '--repo' && argv[i + 1]) {
      out.repo = String(argv[i + 1]).trim().replace(/^https?:\/\/github\.com\//i, '').replace(/\.git$/i, '');
      i += 1;
    }
  }
  return out;
}

const args = parseArgs(process.argv.slice(2));
const pluginPath = path.join(ROOT_DIR, 'plugin.json');
const pluginJson = JSON.parse(fs.readFileSync(pluginPath, 'utf8'));
const version = String(pluginJson.version || '0.2.0').trim();

const distDir = path.join(ROOT_DIR, 'dist');
fs.mkdirSync(distDir, { recursive: true });
const zipName = `agy-bot-v${version}.zip`;
const zipPath = path.join(distDir, zipName);
if (fs.existsSync(zipPath)) {
  fs.rmSync(zipPath, { force: true });
}

const candidates = [
  'plugin.json',
  'LICENSE',
  'README.md',
  'README_ZH.md',
  'assets',
  'skills',
  'sidecars/client/sidecar.json',
  'sidecars/client/main.mjs',
  'sidecars/client/server',
  'sidecars/client/web',
].filter((rel) => fs.existsSync(path.join(ROOT_DIR, rel)));

execFileSync('zip', ['-r', '-q', zipPath, ...candidates, '-x', '*.DS_Store', '*/__pycache__/*'], {
  cwd: ROOT_DIR,
  stdio: 'inherit',
});

const zipBuffer = fs.readFileSync(zipPath);
const sha256 = crypto.createHash('sha256').update(zipBuffer).digest('hex');

console.log(`Built: ${zipPath} (${zipBuffer.length} bytes)`);
console.log(`SHA-256: ${sha256}`);

if (args.repo) {
  const repoUrl = `https://github.com/${args.repo}`;
  const releaseUrl = `${repoUrl}/releases/download/v${version}/${zipName}`;
  const logoUrl = `https://raw.githubusercontent.com/${args.repo}/main/assets/logo.svg`;

  pluginJson.homepage = repoUrl;
  pluginJson.repository = repoUrl;
  fs.writeFileSync(pluginPath, `${JSON.stringify(pluginJson, null, 2)}\n`, 'utf8');

  const mpPath = path.join(ROOT_DIR, 'marketplace.json');
  if (fs.existsSync(mpPath)) {
    const mp = JSON.parse(fs.readFileSync(mpPath, 'utf8'));
    if (Array.isArray(mp.plugins) && mp.plugins[0]) {
      mp.plugins[0].version = version;
      mp.plugins[0].logo = logoUrl;
      mp.plugins[0].homepage = repoUrl;
      mp.plugins[0].repository = repoUrl;
      mp.plugins[0].source = {
        type: 'archive',
        url: releaseUrl,
        sha256,
      };
    }
    fs.writeFileSync(mpPath, `${JSON.stringify(mp, null, 2)}\n`, 'utf8');
  }
  console.log(`Updated plugin.json and marketplace.json for ${repoUrl}`);
}
