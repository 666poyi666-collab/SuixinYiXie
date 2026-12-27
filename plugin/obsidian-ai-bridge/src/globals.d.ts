declare module "*?raw" {
  const content: string;
  export default content;
}

declare module "pdfjs-dist/legacy/build/pdf.mjs" {
  export * from "pdfjs-dist/types/src/pdf";
}

declare module "jpeg-js" {
  export function encode(
    image: { data: Uint8Array; width: number; height: number },
    quality?: number,
  ): { data: Uint8Array; width: number; height: number };
  export function decode(
    data: Uint8Array,
    options?: { useTArray?: boolean; formatAsRGBA?: boolean },
  ): { data: Uint8Array; width: number; height: number };
}
