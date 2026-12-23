/**
 * @fileoverview Model of the table of the devices or hosts that a
 * change could not be applied to.
 */

/** A device or host that could not be updated. */
export interface ApplyFailure {
  /** Device ID or host name. */
  readonly id: string;
  /** The dimension that could not be applied, when several were applied. */
  readonly dimensionName?: string;
  readonly reason: string;
}
