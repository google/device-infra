/**
 * @fileoverview Parsing, placeholder, and validation helpers for 1P config
 * principal names (owners, executors, and host admins), matching ConfigVerifier.
 */

/** Placeholder owner stored on unclaimed 1P devices. */
export const PLACEHOLDER_OWNER = 'mobileharness-device-default-owner';

/** Placeholder executor stored on unclaimed 1P devices. */
export const PLACEHOLDER_EXECUTOR = 'mobileharness-device-default-executor';

/** Maximum character length accepted for a single principal name. */
export const MAX_PRINCIPAL_LENGTH = 128;

/**
 * Default maximum number of principals allowed when adding or replacing.
 * `ConfigVerifier.verifyPrincipals` enforces this limit across owners and
 * executors combined (and host admins plus default executors on hosts), so
 * dual-field dialogs should pass a shared remaining budget to `maxNames`.
 */
export const DEFAULT_MAX_PRINCIPALS = 100;

/** Role that selects the reserved-name validation message. */
export type PrincipalRole = 'owner' | 'executor' | 'host_admin';

/** One suggestion shown in the principal input autocomplete menu. */
export interface PrincipalSuggestion {
  readonly name: string;
  readonly meta?: string;
}

/** Supporting text and optional tone shown beneath the principal input. */
export interface PrincipalSupport {
  readonly text: string;
  readonly tone?: '' | 'warn' | 'error';
}

const PRINCIPAL_PATTERN = /^(?:user:|mdb:)?[a-zA-Z0-9._-]+$/;
const SLASH_PREFIX_PATTERN = /^(user|mdb)\/([a-zA-Z0-9._-]+)$/i;
const PREFIX_PATTERN = /^(user|mdb):/;
const SPLIT_PATTERN = /[\s,;]+/;
const GOOGLE_DOMAIN_PATTERN = /@google\.com$/i;

function getPublicError(role: PrincipalRole): string {
  switch (role) {
    case 'owner':
      return '"public" can\u2019t be an owner. Leave Owners empty instead.';
    case 'executor':
      return '"public" can\u2019t be an executor.';
    case 'host_admin':
      return (
        '"public" can\u2019t be a host admin. ' +
        'Leave Host admins empty instead.'
      );
    default: {
      const unreachable: never = role;
      throw new Error(`Unexpected principal role: ${String(unreachable)}`);
    }
  }
}

/** Returns whether `name` is the default owner or executor placeholder. */
export function isPlaceholderPrincipal(name: string): boolean {
  return name === PLACEHOLDER_OWNER || name === PLACEHOLDER_EXECUTOR;
}

/** Returns `names` with default owner and executor placeholders removed. */
export function getRealPrincipals(names: readonly string[]): string[] {
  return names.filter((name) => !isPlaceholderPrincipal(name));
}

/** Returns whether `owners` is non-empty and contains only placeholders. */
export function isUnclaimedOwners(owners: readonly string[]): boolean {
  return owners.length > 0 && getRealPrincipals(owners).length === 0;
}

/** Returns the display label for a principal chip or row. */
export function getPrincipalLabel(name: string): string {
  return name === PLACEHOLDER_OWNER ? 'Unclaimed' : name;
}

/**
 * Splits raw input on whitespace, commas, or semicolons and strips
 * `@google.com`.
 */
export function parsePrincipals(raw: string): string[] {
  return raw
    .split(SPLIT_PATTERN)
    .map((part) => part.trim().replace(GOOGLE_DOMAIN_PATTERN, ''))
    .filter(Boolean);
}

/**
 * Validates one principal name against ConfigVerifier rules and returns an
 * error message, or an empty string when valid.
 */
export function getPrincipalError(
  name: string,
  role: PrincipalRole = 'owner',
): string {
  if (name.length > MAX_PRINCIPAL_LENGTH) {
    return 'Names can have up to 128 characters.';
  }
  if (!PRINCIPAL_PATTERN.test(name)) {
    const slash = SLASH_PREFIX_PATTERN.exec(name);
    if (slash && slash[2].toLowerCase() !== 'public') {
      const prefix = slash[1].toLowerCase();
      return `Write ${prefix}: instead of ${prefix}/, or leave the prefix out.`;
    }
    return 'Use letters, numbers, dots, dashes and underscores.';
  }
  if (name.replace(PREFIX_PATTERN, '').toLowerCase() === 'public') {
    return getPublicError(role);
  }
  return '';
}

/** Deduplicates `names` case-insensitively while keeping the first casing. */
export function dedupePrincipals(names: readonly string[]): string[] {
  const seen = new Set<string>();
  const result: string[] = [];
  for (const name of names) {
    const key = name.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    result.push(name);
  }
  return result;
}
