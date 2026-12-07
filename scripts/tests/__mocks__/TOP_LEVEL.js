class Logger {
  constructor() {}
  log() {}
  warn() {}
  error() {}
  secret(value) {
    return String(value);
  }
}

module.exports = { Logger };
