import { Timers } from "../timer";
import type { Function } from "@types";

export class InstanceManager<T> {
  #deleteInstanceAfter: number;

  #onDestroy?: Function<[], void>;
  #getClass: () => T;
  #instance: T | null = null;

  #intervalId: number | null = null;

  private _clearInterval() {
    if (this.#intervalId) Timers.clearInterval(this.#intervalId);
    this.#intervalId = null;
  }

  public destroy() {
    this._clearInterval();
    if (!this.#instance) return;

    if (
      typeof this.#instance === "object" &&
      "destroy" in (this.#instance ?? {})
    ) {
      (this.#instance as { destroy?: () => void }).destroy?.();
    }

    this.#instance = null;

    if (this.#onDestroy) this.#onDestroy();
  }

  public startTimer() {
    this._clearInterval();

    this.#intervalId = Timers.setInterval(
      () => this.destroy(),
      this.#deleteInstanceAfter,
    );
  }

  public get instance() {
    this._clearInterval();
    if (!this.#instance) this.#instance = this.#getClass();
    return this.#instance;
  }

  constructor(
    getClass: Function<[], T & { destroy: Function<[], void> }>,
    deleteInstanceAfter: number,
    onDestroy?: Function<[], void>,
  ) {
    this.#getClass = getClass;
    this.#deleteInstanceAfter = deleteInstanceAfter;
    this.#onDestroy = onDestroy;
  }
}
