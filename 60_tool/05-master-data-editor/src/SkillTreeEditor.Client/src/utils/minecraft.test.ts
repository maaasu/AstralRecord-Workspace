import { describe, expect, it } from 'vitest'
import { minecraftHeadTextureUrl, minecraftIconName, minecraftIconUrl, stripMinecraftFormatting } from './minecraft'

describe('minecraft utilities', () => {
  it('builds an encoded icon proxy URL for string icons', () => {
    expect(minecraftIconName(' NETHER_STAR ')).toBe('NETHER_STAR')
    expect(minecraftIconUrl('NETHER_STAR', 3)).toBe('/api/minecraft-icons/NETHER_STAR?revision=3')
  })

  it('does not request an icon for non-string schema values', () => {
    expect(minecraftIconUrl({ material: 'STONE' })).toBeNull()
  })

  it('keeps the fallback for missing head textures and rejects URLs outside the Minecraft texture host', () => {
    expect(minecraftHeadTextureUrl('PLAYER_HEAD', undefined)).toBeNull()
    expect(minecraftHeadTextureUrl('PLAYER_HEAD', 'invalid base64')).toBeNull()
    const texture = (url: string) => btoa(JSON.stringify({ textures: { SKIN: { url } } }))
    expect(minecraftHeadTextureUrl('PLAYER_HEAD', texture('https://example.com/texture/abc123'))).toBeNull()
    expect(minecraftHeadTextureUrl('PLAYER_HEAD', texture('https://textures.minecraft.net/texture/abc123?redirect=1'))).toBeNull()
    expect(minecraftHeadTextureUrl('STONE', texture('https://textures.minecraft.net/texture/abc123'))).toBeNull()
    expect(minecraftHeadTextureUrl('minecraft:player_head', texture('http://textures.minecraft.net/texture/ABc123')))
      .toBe('/api/minecraft-npc-skins/abc123')
  })

  it('removes legacy Minecraft formatting from editor labels', () => {
    expect(stripMinecraftFormatting('&d&l旅立ちの§b記録')).toBe('旅立ちの記録')
  })
})
