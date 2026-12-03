// What another plugin ships for its providers (docs/extending.md): it adds
// them to build-ui's Providers interface, so ui.query and ui.watch check
// their arguments and answers like the shipped ones. The module name is the
// path to build-ui.d.ts from this file; next to a copy of it, './build-ui'.
export {};

declare module '../../types/build-ui' {
  interface Providers {
    lastSuccess: { args: { job: string }; answer: LastSuccess };
  }
}

/** The job's last successful build; number is null when there is none. */
export interface LastSuccess {
  number: number | null;
  timestamp?: number;
}
