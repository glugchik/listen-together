/** Настраиваемые лимиты сервера. В тестах их можно уменьшать. */
export interface Limits {
  /** Максимальный размер одного сообщения, байт. */
  maxMessageBytes: number;
  maxQueueLength: number;
  maxMembersPerRoom: number;
  /** Сколько команд в секунду может слать одно соединение (в среднем). */
  commandsPerSecond: number;
  /** Сколько команд можно прислать «пачкой» сразу. */
  commandBurst: number;
  /** Сколько сообщений подряд можно прислать сверх лимита до отключения. */
  maxStrikes: number;
  maxConnectionsPerIp: number;
  /** Сколько комнат одновременно может существовать от одного IP. */
  maxRoomsPerIp: number;
  maxRooms: number;
  /** Попыток create/join с одного IP в минуту (защита от перебора кодов). */
  joinAttemptsPerMinute: number;
  /** Через сколько удаляется пустая комната. */
  emptyRoomTtlMs: number;
  /** Как часто проверять, что соединение живо. */
  heartbeatIntervalMs: number;
}

export const DEFAULT_LIMITS: Limits = {
  maxMessageBytes: 4 * 1024,
  maxQueueLength: 200,
  maxMembersPerRoom: 50,
  commandsPerSecond: 10,
  commandBurst: 20,
  maxStrikes: 50,
  maxConnectionsPerIp: 10,
  maxRoomsPerIp: 3,
  maxRooms: 1000,
  joinAttemptsPerMinute: 10,
  emptyRoomTtlMs: 5 * 60 * 1000,
  heartbeatIntervalMs: 30 * 1000,
};
