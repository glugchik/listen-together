/**
 * Логи: только события и счётчики. Никаких IP-адресов, ников, паролей и токенов.
 */
export function log(event: string, fields: Record<string, number | string | boolean> = {}): void {
  if (process.env.NODE_ENV === 'test') return;
  console.log(JSON.stringify({ t: new Date().toISOString(), event, ...fields }));
}
