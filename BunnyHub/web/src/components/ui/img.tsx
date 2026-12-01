import { getImageProps, type ImageProps } from "next/image";

/**
 * next/image without inline styles. next/image writes a style="" attribute (for example color:transparent, or the
 * fill positioning), which the strict CSP (no 'unsafe-inline' for styles) blocks. This keeps everything next/image
 * does (resizing, srcset, lazy loading, remotePatterns) and leaves the layout to classes.
 */
export function Img(props: ImageProps) {
  const { props: p } = getImageProps(props);
  // eslint-disable-next-line @typescript-eslint/no-unused-vars
  const { style, ...rest } = p;
  // eslint-disable-next-line @next/next/no-img-element, jsx-a11y/alt-text
  return <img {...rest} />;
}
