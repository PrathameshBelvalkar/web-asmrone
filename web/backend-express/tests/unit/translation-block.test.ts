import { MockAgent } from 'undici';
import { afterEach, describe, expect, it } from 'vitest';
import {
  configureTranslator,
  TranslationError,
  TranslationPaused,
  translateText,
} from '../../src/extension/asmrone/translation/gtx-translator.js';
import { ENGLISH } from '../../src/extension/asmrone/languages.js';

const SORRY = '<html><head><title>Sorry...</title></head>unusual traffic from your computer network</html>';
const ok = (text: string) => JSON.stringify([[[text, 'x', null, null, 1]]]);

describe('Google translate block', () => {
  let agent: MockAgent;
  let now = 0;
  let requests = 0;

  function setUp(replies: (() => { statusCode: number; data: string })[]): void {
    agent = new MockAgent();
    agent.disableNetConnect();
    requests = 0;
    now = 0;
    agent
      .get('https://translate.googleapis.com')
      .intercept({ path: /translate_a\/single/, method: 'GET' })
      .reply(() => {
        const reply = replies[Math.min(requests, replies.length - 1)]!;
        requests++;
        return reply();
      })
      .persist();
    configureTranslator({ dispatcher: agent, now: () => now });
  }

  afterEach(async () => {
    await agent.close();
  });

  it('a 429 pauses translation 15 minutes, with no request until the pause ends', async () => {
    setUp([() => ({ statusCode: 429, data: SORRY }), () => ({ statusCode: 200, data: ok('dog') })]);
    await expect(translateText('猫', ENGLISH)).rejects.toBeInstanceOf(TranslationError);
    await expect(translateText('犬', ENGLISH)).rejects.toBeInstanceOf(TranslationPaused);
    expect(requests).toBe(1);
    now += 15 * 60_000;
    expect(await translateText('犬', ENGLISH)).toBe('dog');
    expect(requests).toBe(2);
  });

  it('the bot-check page with a 403 counts as a block too', async () => {
    setUp([() => ({ statusCode: 403, data: SORRY })]);
    await expect(translateText('猫', ENGLISH)).rejects.toBeInstanceOf(TranslationError);
    await expect(translateText('猫', ENGLISH)).rejects.toBeInstanceOf(TranslationPaused);
    expect(requests).toBe(1);
  });
});
