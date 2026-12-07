export declare class Logger {
  log: (...args: unknown[]) => void;
  warn: (...args: unknown[]) => void;
  error: (...args: unknown[]) => void;
  secret: (value: unknown) => string;

  constructor(str: string): void;
}
