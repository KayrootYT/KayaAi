import { SarvamAIClient } from "sarvamai";
import { writeFileSync } from "node:fs";

const apiKey = process.env.SARVAM_API_KEY;
if (!apiKey) throw new Error("SARVAM_API_KEY is not set");

const client = new SarvamAIClient({ apiSubscriptionKey: apiKey });
const response = await client.textToSpeech.convert({
  text: "नमस्ते Kaya, यह Sarvam Bulbul की Hindi English आवाज़ का पहला test है.",
  language_code: "hi-IN",
  model: "bulbul:v4-flash",
  speaker: "simran_enhi_companion",
});

if (!response.audios?.[0]) throw new Error("Sarvam returned no audio");
writeFileSync("sarvam_first_tts.wav", Buffer.from(response.audios[0], "base64"));
console.log("Sarvam TTS call succeeded: sarvam_first_tts.wav");
