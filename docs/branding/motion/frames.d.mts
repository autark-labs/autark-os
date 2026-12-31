type Transition = { readonly key: string; readonly ms: number };
export const night: string;
export const doorToBays: Transition;
export const intoTheBays: Transition;
export function duration(motion: Transition, full?: boolean): number;
export function makeRenderer(labs: string, os: string, options?: { inline?: boolean }): (motion: Transition, time: number, full?: boolean) => string;
