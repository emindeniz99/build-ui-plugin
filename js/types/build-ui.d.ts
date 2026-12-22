// Types for build-ui form modules: the mount contract (docs/reference.md,
// "The module contract"; docs/design.md section 2) and what each runtime passes as
// `runtime`. Self-contained, so a copy works in any repository.
//
// In a module file:
//
//   // @ts-check
//   /** @type {import('./build-ui').MountFor<'preact11-htm3', { branch: string }>} */
//   export default function mount({ root, ui, runtime: { html, render, useState } }) { ... }

/** JSON as the controller stores it. */
export type Json = null | boolean | number | string | Json[] | { [key: string]: Json };

/**
 * The controller's JSON Schema subset (docs/reference.md, "Validation and limits"), plus annotations and x- extensions.
 * Typed for a form that reads its own schema (ui.schema.properties.env.enum.map(...)): its values are any, and the
 * boolean schemas that properties and items may hold are left out.
 */
export interface JsonSchema {
  type?: JsonSchemaType | JsonSchemaType[];
  enum?: any[];
  const?: any;
  /** The choices of a field, each with its label; no other use of oneOf is supported. */
  oneOf?: Choice[];
  required?: string[];
  properties?: { [name: string]: JsonSchema };
  additionalProperties?: JsonSchema | boolean;
  minProperties?: number;
  maxProperties?: number;
  items?: JsonSchema;
  minItems?: number;
  maxItems?: number;
  uniqueItems?: boolean;
  minLength?: number;
  maxLength?: number;
  pattern?: string;
  minimum?: number;
  maximum?: number;
  exclusiveMinimum?: number;
  exclusiveMaximum?: number;
  title?: string;
  description?: string;
  default?: any;
  examples?: any[];
  format?: string;
  readOnly?: boolean;
  writeOnly?: boolean;
  deprecated?: boolean;
  $schema?: string;
  $id?: string;
  $comment?: string;
  'x-git-ref'?: true | 'branch' | 'tag' | 'any';
  /** Next to `x-git-ref`: which repository to look in, as {@link GitRefsArgs.repository}. */
  'x-git-repository'?: string;
  /** On a property: shown, and required if `required` names it, only while this holds. */
  'x-show-if'?: ShowIf;
  /** schema-form offers these choices; the controller does not check the value against them. */
  'x-enum-from'?: EnumFrom;
  'x-widget'?: 'textarea';
  [extension: `x-${string}`]: unknown;
}
/** Properties of the same object and the value, or one of the values, each must have. */
export interface ShowIf { [sibling: string]: Scalar | Scalar[] }
type Scalar = null | boolean | number | string;
/** One choice of `oneOf`. With x-show-if the controller allows it only while that holds. */
export interface Choice { const: any; title?: string; $comment?: string; 'x-show-if'?: ShowIf; [extension: `x-${string}`]: unknown }
/** Where schema-form asks for the choices of a field. */
export interface EnumFrom {
  /** A provider or a configured data source, as for `ui.query`. */
  query: string;
  /** `{name}` in a string is the value of the property `name` of the same object. */
  args?: { [name: string]: string | number | boolean };
  /** JSON Pointer to the list in the answer; the answer itself without it. */
  items?: string;
  /** JSON Pointer to the value in each entry of the list; the entry itself without it. */
  value?: string;
  /** JSON Pointer to the label in each entry; the value without it. */
  label?: string;
}
export type JsonSchemaType = 'string' | 'number' | 'integer' | 'boolean' | 'object' | 'array' | 'null';

// ---- data providers ------------------------------------------------------

export interface JenkinsRunsArgs { job: string; limit?: number; parameter?: string }
export interface JenkinsRun {
  number: number;
  displayName: string;
  description: string | null;
  /** null while the build runs. */
  result: 'SUCCESS' | 'UNSTABLE' | 'FAILURE' | 'NOT_BUILT' | 'ABORTED' | null;
  building: boolean;
  timestamp: number;
  duration: number;
  url: string;
  /** Present when the query names `parameter`: that run's value of it, or null. */
  config?: Json;
}

export interface GitRefsArgs {
  job: string;
  /** A repository's name from the parameter's `repositories` field, or a glob (`*`, `?`) of the URL of one the job checks out. */
  repository?: string;
  branches?: string;
  tags?: string;
  search?: string;
  sort?: 'name' | 'version-desc';
  offset?: number;
  limit?: number;
}
export interface GitRef { name: string; sha: string; repository: string }
export interface GitRefs {
  branches: GitRef[];
  tags: GitRef[];
  /** Entries that pass the filters, before `offset` and `limit`. */
  total: { branches: number; tags: number };
}

export interface ArgoCdAppArgs { app: string; server?: string }
export interface ArgoCdApp {
  name: string | null;
  project: string | null;
  namespace: string | null;
  health: string | null;
  sync: string | null;
  revision: string | null;
  operation: string | null;
  reconciledAt: string | null;
  images: string[];
}

/** What this Jenkins offers: every id `ui.query` answers, and the configured ArgoCD servers. */
export interface DataSources { providers: string[]; argoCdServers: string[] }

/** The providers the plugin ships; other plugins and configured sources add their own ids. */
export interface Providers {
  jenkinsRuns: { args: JenkinsRunsArgs; answer: JenkinsRun[] };
  gitRefs: { args: GitRefsArgs; answer: GitRefs };
  argoCdApp: { args: ArgoCdAppArgs; answer: ArgoCdApp };
  dataSources: { args: Record<string, never>; answer: DataSources };
}

export interface QueryOptions { signal?: AbortSignal }
/** Milliseconds between answers: default 10 000, at least 5 000. */
export interface WatchOptions { every?: number }
/** Gets each answer, or undefined and the error when a query fails. */
export type OnAnswer<T> = (answer: T | undefined, error: Error | null) => void;

// ---- the contract --------------------------------------------------------

/** The value channel between the form and what Jenkins submits. */
export interface Ui<V = any> {
  /**
   * The current value, parsed from the JSON field. After a refused submit it is the value the controller
   * refused, so it may lack required properties.
   */
  readonly value: V;
  /**
   * Replaces the value the form submits. Jenkins submits what this got last, not what the fields show, so
   * pass everything the form shows. Throws a TypeError for `undefined`, which JSON cannot hold, and
   * leaves the value as it was; pass `null` or `{}` for an empty value. Does nothing once `signal` has fired.
   */
  setValue(next: V): void;
  /**
   * Calls a data provider on the controller as the current user. Rejects with an Error whose message is for the
   * person at the form (the provider's own reason, where it gave one) and whose cause is the technical line.
   */
  query<P extends keyof Providers>(provider: P, ...rest: {} extends Providers[P]['args']
    ? [args?: Providers[P]['args'], options?: QueryOptions]
    : [args: Providers[P]['args'], options?: QueryOptions]): Promise<Providers[P]['answer']>;
  /** Any other provider id; a shipped id never falls through to this, so its arguments stay checked. */
  query<T = any, P extends string = string>(provider: P & (P extends keyof Providers ? never : unknown),
    args?: { [key: string]: Json | undefined }, options?: QueryOptions): Promise<T>;
  /**
   * Queries a provider now and then every `every` ms until the returned function runs or the form goes away.
   * Waits while the page is hidden, and after each failure waits twice as long, up to 5 minutes.
   */
  watch<P extends keyof Providers>(provider: P, args: Providers[P]['args'],
    onAnswer: OnAnswer<Providers[P]['answer']>, options?: WatchOptions): () => void;
  watch<T = any, P extends string = string>(provider: P & (P extends keyof Providers ? never : unknown),
    args: { [key: string]: Json | undefined }, onAnswer: OnAnswer<T>, options?: WatchOptions): () => void;
  /** Full name of the job, '' outside a job. */
  readonly job: string;
  /** The parameter's name, as in params.NAME. */
  readonly name: string;
  /** The parsed schema, or null without one (and always null in a uiPanel). */
  readonly schema: JsonSchema | null;
}

export interface MountContext<R = Runtime, V = any> {
  /** The element to draw into, inside the form's shadow root. */
  root: HTMLElement;
  ui: Ui<V>;
  runtime: R;
  /**
   * Aborts when the form goes away, also when the user takes the JSON field instead. From then on
   * `ui.setValue` does nothing, `ui.query` rejects and `ui.watch` asks nothing.
   */
  signal: AbortSignal;
}

export type Cleanup = () => void;
export type Mount<R = Runtime, V = any> = (context: MountContext<R, V>) => void | Cleanup | Promise<void | Cleanup>;

/** The mount function of a module for one runtime id. */
export type MountFor<Id extends RuntimeId, V = any> = Mount<Runtimes[Id], V>;

// ---- runtimes ------------------------------------------------------------

/** A Preact node; what html`` returns. */
export type VNode = { type: unknown; props: { [key: string]: unknown }; key?: unknown };
export type ComponentChild = VNode | string | number | bigint | boolean | null | undefined | ComponentChild[];
export type FunctionComponent<P = {}> = (props: P & { children?: ComponentChild }) => ComponentChild;
export interface Ref<T> { current: T }
export interface Context<T> { Provider: FunctionComponent<{ value: T }>; Consumer: unknown }
type StateUpdater<S> = (value: S | ((previous: S) => S)) => void;
type Inputs = readonly unknown[];

/** `preact11-htm3`: Preact 11.3.0 and htm 3.1.1. */
export interface Preact11Htm3 {
  html(strings: TemplateStringsArray, ...values: unknown[]): ComponentChild;
  h(type: string | FunctionComponent<any>, props?: { [key: string]: unknown } | null, ...children: ComponentChild[]): VNode;
  render(vnode: ComponentChild, parent: Element | DocumentFragment): void;
  Fragment: FunctionComponent;
  createContext<T>(defaultValue: T): Context<T>;
  createRef<T = any>(): Ref<T | null>;
  cloneElement(vnode: VNode, props?: { [key: string]: unknown } | null, ...children: ComponentChild[]): VNode;
  toChildArray(children: ComponentChild): (VNode | string | number)[];
  useState<S>(initial: S | (() => S)): [S, StateUpdater<S>];
  useState<S = undefined>(): [S | undefined, StateUpdater<S | undefined>];
  useEffect(effect: () => void | (() => void), inputs?: Inputs): void;
  useLayoutEffect(effect: () => void | (() => void), inputs?: Inputs): void;
  useMemo<T>(factory: () => T, inputs: Inputs | undefined): T;
  useCallback<T extends Function>(callback: T, inputs: Inputs): T;
  useRef<T>(initial: T): Ref<T>;
  useRef<T>(initial: T | null): Ref<T | null>;
  useRef<T = undefined>(): Ref<T | undefined>;
  useReducer<S, A>(reducer: (state: S, action: A) => S, initial: S): [S, (action: A) => void];
  useReducer<S, A, I>(reducer: (state: S, action: A) => S, initialArg: I, init: (arg: I) => S): [S, (action: A) => void];
  useContext<T>(context: Context<T>): T;
  useId(): string;
}

/** Alpine 3.17.6's global object; only the parts forms use are typed. */
export interface AlpineGlobal {
  /** `this` in the object's methods is the component with Alpine's own members ($watch, $refs), untyped here. */
  data(name: string, factory: (...args: any[]) => object & ThisType<any>): void;
  store(name: string, value?: unknown): any;
  /** Throws in build-ui: it would start Alpine on the whole Jenkins page. Return start(root) instead. */
  start(): never;
  [member: string]: any;
}

/** `alpine3-csp` and `alpine3`. */
export interface AlpineRuntime {
  Alpine: AlpineGlobal;
  /** Starts Alpine inside root only; returns the cleanup that stops it. */
  start(root: Element): Cleanup;
}

/** `schema-form` draws the form itself; a module is not needed. */
export interface SchemaFormRuntime {
  mount: Mount<SchemaFormRuntime>;
}

/** `vue3`: Vue 3.5's whole API, untyped here; Vue's own types apply where `vue` is installed. */
export type Vue3Runtime = { [member: string]: any };

/** What `runtime` holds, per runtime id (contract.json lists the ids). */
export interface Runtimes {
  none: {};
  'preact11-htm3': Preact11Htm3;
  'schema-form': SchemaFormRuntime;
  'alpine3-csp': AlpineRuntime;
  alpine3: AlpineRuntime;
  vue3: Vue3Runtime;
}
export type RuntimeId = keyof Runtimes;
export type Runtime = Runtimes[RuntimeId];
